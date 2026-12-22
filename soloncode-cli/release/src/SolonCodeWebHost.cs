using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Forms;

// 构建：release/src/build.cmd（.NET Framework 4.x 自带 csc，Win10 / Win11 / Server 2016+ 均可运行）。
// 兼容基线是 Windows Server 2016（= Win10 1607）：这里只用 Win7 起就有的 Shell/User32 API，
// 高 DPI 由清单声明（1607 不认 PerMonitorV2 时按清单里的 true/pm 退回 Per-Monitor V1）。

internal static class Native {
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    internal static extern int SetCurrentProcessExplicitAppUserModelID(string appId);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] internal static extern IntPtr CreatePopupMenu();
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] internal static extern bool AppendMenu(IntPtr menu, uint flags, UIntPtr id, string text);
    [DllImport("user32.dll")] internal static extern bool GetCursorPos(out Point point);
    [DllImport("user32.dll")] internal static extern uint TrackPopupMenuEx(IntPtr menu, uint flags, int x, int y, IntPtr owner, IntPtr parameters);
    [DllImport("user32.dll")] internal static extern bool DestroyMenu(IntPtr menu);
    [DllImport("user32.dll")] internal static extern bool SetForegroundWindow(IntPtr hwnd);
    [DllImport("user32.dll")] internal static extern bool PostMessage(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam);
}

internal sealed class TaskbarHostForm : Form {
    internal Action CloseRequested;
    private const int WM_SYSCOMMAND = 0x0112;
    private const int SC_CLOSE = 0xF060;
    private const int SC_RESTORE = 0xF120;
    private const int WM_CLOSE = 0x0010;
    private const int WM_SIZE = 0x0005;
    private const int SIZE_RESTORED = 0;
    protected override void WndProc(ref Message m) {
        if (m.Msg == WM_CLOSE) {
            // Windows 任务栏右键菜单的“关闭窗口”最终发 WM_CLOSE。
            // 交给宿主统一执行退出，不再被 FormClosing 取消成“点了没反应”。
            if (CloseRequested != null) CloseRequested();
            return;
        }
        if (m.Msg == WM_SYSCOMMAND && ((int)m.WParam.ToInt64() & 0xFFF0) == SC_CLOSE) {
            // 任务栏右键菜单的“关闭窗口”发送 SC_CLOSE，而不是 WM_CLOSE。
            // 两条路径都必须走同一个退出流程，不能只关掉 1x1 宿主而留下 Java。
            if (CloseRequested != null) CloseRequested();
            return;
        }
        if (m.Msg == WM_SYSCOMMAND && ((int)m.WParam.ToInt64() & 0xFFF0) == SC_RESTORE) {
            // 任务栏按钮只代表后台 Web 应用状态，不是控制面板；恢复时保持最小化，绝不打开浏览器。
            base.WndProc(ref m);
            KeepMinimized();
            return;
        }
        if (m.Msg == WM_SIZE && m.WParam.ToInt32() == SIZE_RESTORED) {
            // 覆盖 Shell 直接 ShowWindow(SW_RESTORE) 的路径。
            base.WndProc(ref m);
            KeepMinimized();
            return;
        }
        base.WndProc(ref m);
    }
    private void KeepMinimized() {
        if (!IsHandleCreated || IsDisposed) return;
        BeginInvoke((MethodInvoker)delegate {
            if (!IsDisposed) WindowState = FormWindowState.Minimized;
        });
    }
}

internal sealed class SolonCodeWebHost : ApplicationContext {
    internal const string AppUserModelId = "Noear.SolonCode.Web";
    // 每个登录会话一个宿主：重复点击快捷方式不能再多出一个任务栏按钮和托盘图标。
    private const string InstanceMutexName = "Local\\Noear.SolonCode.Web.Host";
    private const int Port = 4808;
    // 首次启动可能要下载 Java、初始化工作区：这段时间内探测不到服务不算退出。
    private static readonly TimeSpan StartupGrace = TimeSpan.FromMinutes(3);
    private readonly string binDir;
    private readonly string launcher;
    private readonly string iconFile;
    private readonly string recordFile;
    private readonly string logFile;
    private readonly string url = "http://localhost:4808/";
    private readonly NotifyIcon tray;
    private readonly TaskbarHostForm form;
    private readonly Button openButton;
    private readonly Label status;
    private readonly System.Windows.Forms.Timer timer;
    private readonly DateTime startedAt = DateTime.Now;
    private Process launcherProcess;
    private bool quitting;
    private bool everReady;
    private int missedChecks;
    private DateTime lastOpen = DateTime.MinValue;

    [STAThread]
    private static void Main(string[] args) {
        bool created;
        using (var mutex = new Mutex(true, InstanceMutexName, out created)) {
            if (!created) {
                // 已有宿主（任务栏按钮、托盘图标都在它那里）：只让启动器打开浏览器或补启服务。
                if (!HasHostOnly(args)) StartLauncherDetached(BinDirectory());
                return;
            }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            // 必须与快捷方式上写的 System.AppUserModel.ID 一致（shortcut.ps1），
            // 否则固定到任务栏的图标与运行中的窗口分成两个按钮。
            try { Native.SetCurrentProcessExplicitAppUserModelID(AppUserModelId); } catch { }
            Application.Run(new SolonCodeWebHost(args));
            GC.KeepAlive(mutex);
        }
    }

    private SolonCodeWebHost(string[] args) {
        binDir = BinDirectory();
        launcher = Path.Combine(binDir, "soloncode-web.ps1");
        iconFile = Path.Combine(Path.Combine(binDir, "icons"), "soloncode.ico");
        var home = Directory.GetParent(binDir).FullName;
        recordFile = Path.Combine(home, "web-instance-4808.json");
        logFile = Path.Combine(home, "web-launcher.log");

        form = new TaskbarHostForm {
            Text = "SolonCode Web", Icon = LoadIcon(),
            // 这是一个只用于持有任务栏身份的不可见宿主，不再创建可被用户看到的控制面板。
            // 任务栏点击恢复时最多短暂恢复这个 1x1 窗口，用户不会看到白色对话框。
            ClientSize = new Size(1, 1), Location = new Point(-32000, -32000),
            StartPosition = FormStartPosition.Manual, ShowInTaskbar = true,
            MinimizeBox = true, MaximizeBox = false, FormBorderStyle = FormBorderStyle.None,
            Opacity = 0, WindowState = FormWindowState.Minimized
        };
        form.CloseRequested = delegate { Quit(); };
        var title = new Label { Text = "SolonCode Web", AutoSize = true, Font = new Font("Segoe UI", 16), Location = new Point(28, 24) };
        status = new Label { Text = "Starting SolonCode Web...", AutoSize = true, Location = new Point(30, 68) };
        var description = new Label { Text = "Your coding workspace opens in the default browser.", AutoSize = true, Location = new Point(30, 94) };
        openButton = new Button { Text = IsChinese() ? "打开" : "Open", Enabled = false, Size = new Size(145, 36), Location = new Point(28, 135) };
        openButton.Click += delegate { Open(); };
        var quitButton = new Button { Text = IsChinese() ? "退出" : "Quit", Size = new Size(110, 36), Location = new Point(185, 135) };
        quitButton.Click += delegate { Quit(); };
        form.Controls.AddRange(new Control[] { title, status, description, openButton, quitButton });

        tray = new NotifyIcon { Text = "SolonCode Web", Icon = LoadIcon(), Visible = true };
        tray.MouseUp += delegate(object sender, MouseEventArgs e) {
            if (e.Button == MouseButtons.Right) ShowModernMenu();
        };
        tray.DoubleClick += delegate { Open(); };
        tray.BalloonTipTitle = "SolonCode Web";

        // 快捷方式直接指向这个 EXE；只有启动器内部传入 --host-only 时才不再启动 Java。
        // 这样用户不会先看到 PowerShell 窗口，也不会触发 PowerShell 的确认/错误对话框。
        if (!HasHostOnly(args)) launcherProcess = StartLauncher();

        timer = new System.Windows.Forms.Timer { Interval = 2000 };
        timer.Tick += delegate { CheckReady(); };
        timer.Start();
        // 任务栏图标由这个真实 EXE 窗口持有，但不在启动时弹出一个“控制面板”窗口。
        // 用户点击任务栏按钮时仍保持最小化；页面通过“打开”入口进入默认浏览器。
        form.Show();
        Log("Native Windows app host started (OS " + Environment.OSVersion.Version + ")");
    }

    private static string BinDirectory() { return AppDomain.CurrentDomain.BaseDirectory.TrimEnd(Path.DirectorySeparatorChar); }
    private static bool HasHostOnly(string[] args) { foreach (var arg in args) if (string.Equals(arg, "--host-only", StringComparison.OrdinalIgnoreCase)) return true; return false; }
    private static string PowerShellExe() { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), "WindowsPowerShell\\v1.0\\powershell.exe"); }
    private static ProcessStartInfo LauncherStartInfo(string dir, string command) {
        return new ProcessStartInfo {
            FileName = PowerShellExe(),
            Arguments = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"" + Path.Combine(dir, "soloncode-web.ps1") + "\" " + command,
            UseShellExecute = false, CreateNoWindow = true, WorkingDirectory = dir
        };
    }
    private static void StartLauncherDetached(string dir) {
        try { using (Process.Start(LauncherStartInfo(dir, "start"))) { } } catch { }
    }
    private Process StartLauncher() {
        try { return Process.Start(LauncherStartInfo(binDir, "start")); }
        catch (Exception e) { Log("Could not start Web service: " + e.Message); status.Text = "Could not start SolonCode Web; see the log."; return null; }
    }
    private void ShowModernMenu() {
        // 交给 Windows Shell 绘制原生系统菜单：由系统负责字体、主题色、高对比度和 DPI，
        // 不再用 WinForms 自绘菜单冒充 Win11 Fluent 控件。
        IntPtr menu = Native.CreatePopupMenu();
        if (menu == IntPtr.Zero) return;
        try {
            Native.AppendMenu(menu, 0, new UIntPtr(1), IsChinese() ? "打开" : "Open");
            Native.AppendMenu(menu, 0x00000800, UIntPtr.Zero, null); // MF_SEPARATOR
            Native.AppendMenu(menu, 0, new UIntPtr(2), IsChinese() ? "退出" : "Quit");
            Point point; if (!Native.GetCursorPos(out point)) return;
            Native.SetForegroundWindow(form.Handle);
            uint selected = Native.TrackPopupMenuEx(menu, 0x0100 | 0x0002, point.X, point.Y, form.Handle, IntPtr.Zero); // RETURNCMD | RIGHTBUTTON
            // 官方要求：TrackPopupMenu 之后给 owner 发一条空消息，否则菜单第二次可能点外面不消失。
            Native.PostMessage(form.Handle, 0, IntPtr.Zero, IntPtr.Zero);
            if (selected == 1) Open();
            else if (selected == 2) Quit();
        } finally { Native.DestroyMenu(menu); }
    }
    private bool IsChinese() { return System.Globalization.CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "zh"; }
    private Icon LoadIcon() { try { return File.Exists(iconFile) ? new Icon(iconFile) : SystemIcons.Application; } catch { return SystemIcons.Application; } }

    private void CheckReady() {
        if (quitting) return;
        bool ready = false;
        try {
            var request = (HttpWebRequest)WebRequest.Create("http://127.0.0.1:" + Port + "/web/instance/info");
            request.Proxy = null; request.Timeout = 1000; request.ReadWriteTimeout = 1000;
            using (var response = request.GetResponse()) using (var reader = new StreamReader(response.GetResponseStream()))
                ready = Regex.IsMatch(reader.ReadToEnd(), "\"product\"\\s*:\\s*\"soloncode\"");
        } catch { }
        openButton.Enabled = ready;
        status.Text = ready ? "SolonCode Web is running" : "Starting SolonCode Web...";
        if (ready) { everReady = true; missedChecks = 0; return; }

        // 启动器先退出且失败（找不到 Java、端口被别的程序占用等）：不留一个没用的任务栏按钮。
        if (!everReady && launcherProcess != null && launcherProcess.HasExited && launcherProcess.ExitCode != 0) {
            Log("Launcher failed (exit code " + launcherProcess.ExitCode + "); host exits");
            Exit();
            return;
        }
        // Java 服务已经结束（命令行 stop、崩溃、被任务管理器结束）：任务栏按钮和托盘图标随之消失。
        // 启动、关停期间端口会短暂不可用，所以要连续失败且确认 Java 进程不在了。
        missedChecks++;
        bool inGrace = !everReady && DateTime.Now - startedAt < StartupGrace;
        if (!inGrace && missedChecks >= 2 && !IsJavaAlive()) {
            Log("SolonCode Web is no longer running; host exits");
            Exit();
        }
    }

    private bool IsJavaAlive() {
        try {
            if (!File.Exists(recordFile)) return false;
            var match = Regex.Match(File.ReadAllText(recordFile), "\"pid\"\\s*:\\s*(\\d+)");
            if (!match.Success) return false;
            using (var process = Process.GetProcessById(int.Parse(match.Groups[1].Value))) {
                return !process.HasExited && Regex.IsMatch(process.ProcessName, "^(?i:javaw?)$");
            }
        } catch { return false; }
    }

    private void Open() {
        if ((DateTime.Now - lastOpen).TotalMilliseconds < 1200) return;
        lastOpen = DateTime.Now;
        try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); }
        catch (Exception e) { Log("Could not open browser: " + e.Message); }
    }

    private void Quit() {
        if (quitting) return;
        try { using (Process.Start(LauncherStartInfo(binDir, "stop-shortcut"))) { } }
        catch (Exception e) { Log("Could not stop Web service: " + e.Message); }
        Exit();
    }

    private void Exit() {
        if (quitting) return;
        quitting = true;
        timer.Stop(); tray.Visible = false; tray.Dispose(); form.Dispose(); ExitThread();
    }

    private void Log(string message) { try { File.AppendAllText(logFile, "[" + DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "] " + message + Environment.NewLine, Encoding.UTF8); } catch { } }
}
