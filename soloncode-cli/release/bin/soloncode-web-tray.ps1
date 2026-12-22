#requires -Version 2.0
# SolonCode Web Windows notification-area host. Uses WinForms for Unicode, modern menus.
param()
$ErrorActionPreference = "Stop"
$BinDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$HomeDir = Split-Path -Parent $BinDir
$Launcher = Join-Path $BinDir "soloncode-web.ps1"
$IconFile = Join-Path (Join-Path $BinDir "icons") "soloncode.ico"
$LogFile = Join-Path $HomeDir "web-launcher.log"
$RecordFile = Join-Path $HomeDir "web-instance-4808.json"
$Port = 4808
$Url = "http://localhost:$Port/"
$Mutex = $null
$Icon = $null
$TaskbarIconResource = $null
$NotifyIconResource = $null
$Popup = $null
$TaskbarForm = $null
$Timer = $null
$MissedChecks = 0
$script:TrayExitRequested = $false
$StartedAt = Get-Date

function Write-TrayLog([string]$Message) {
    try {
        $line = "[{0}] {1}`r`n" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"), $Message
        [System.IO.File]::AppendAllText($LogFile, $line, (New-Object System.Text.UTF8Encoding($false)))
    } catch { }
}

try {
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type -AssemblyName System.Drawing
    $created = $false
    $Mutex = New-Object System.Threading.Mutex($true, "Local\SolonCodeWebTray", [ref]$created)
    if (-not $created) { return }

    $isChinese = [System.Globalization.CultureInfo]::CurrentUICulture.TwoLetterISOLanguageName -eq "zh"
    $openText = "Open"
    $quitText = "Quit"
    if ($isChinese) { $openText = "打开"; $quitText = "退出" }

    # NotifyIcon 的 ContextMenuStrip 是旧 WinForms 菜单，即使换 renderer 也不会变成
    # Win11 Fluent 菜单。这里用 WPF popup 实现圆角、阴影、Segoe UI、主题色和 hover；
    # 这是 Win11 风格仿制菜单，不是 Windows Shell 原生菜单。
    Add-Type -AssemblyName PresentationCore
    Add-Type -AssemblyName PresentationFramework
    Add-Type -AssemblyName WindowsBase

    # 用专属 AppUserModelID，让 Explorer 将此真实可见的 SolonCode Web 窗口
    # 作为独立应用分组，而不是归到 powershell.exe。窗口就是桌面入口，不再用透明占位窗。
    if (-not ([System.Management.Automation.PSTypeName]'SolonCodeTaskbarIdentity').Type) {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class SolonCodeTaskbarIdentity {
    [DllImport("shell32.dll", PreserveSig = true, CharSet = CharSet.Unicode)]
    public static extern int SetCurrentProcessExplicitAppUserModelID(string appID);
}
'@
    }
    $appIdResult = [SolonCodeTaskbarIdentity]::SetCurrentProcessExplicitAppUserModelID("Noear.SolonCode.Web")
    if ($appIdResult -ne 0) { Write-TrayLog "SetCurrentProcessExplicitAppUserModelID returned HRESULT $appIdResult" }

    $TaskbarForm = New-Object System.Windows.Forms.Form
    $TaskbarForm.Text = "SolonCode Web"
    $TaskbarForm.FormBorderStyle = [System.Windows.Forms.FormBorderStyle]::FixedSingle
    $TaskbarForm.MaximizeBox = $false
    $TaskbarForm.MinimizeBox = $true
    $TaskbarForm.ShowInTaskbar = $true
    $TaskbarForm.StartPosition = [System.Windows.Forms.FormStartPosition]::CenterScreen
    $TaskbarForm.ClientSize = New-Object System.Drawing.Size(420, 190)
    $TaskbarForm.Font = New-Object System.Drawing.Font("Segoe UI", 10)
    if (Test-Path -LiteralPath $IconFile -PathType Leaf) {
        $TaskbarIconResource = New-Object System.Drawing.Icon($IconFile)
        $TaskbarForm.Icon = $TaskbarIconResource
    }

    $headline = New-Object System.Windows.Forms.Label
    $headline.Text = "Starting SolonCode Web..."
    $headline.Font = New-Object System.Drawing.Font("Segoe UI", 14, [System.Drawing.FontStyle]::Regular)
    $headline.AutoSize = $true
    $headline.Location = New-Object System.Drawing.Point(28, 26)
    [void]$TaskbarForm.Controls.Add($headline)

    $description = New-Object System.Windows.Forms.Label
    $description.Text = "Your coding workspace is open in your browser."
    $description.AutoSize = $true
    $description.Location = New-Object System.Drawing.Point(30, 66)
    [void]$TaskbarForm.Controls.Add($description)

    $openButton = New-Object System.Windows.Forms.Button
    $openButton.Text = $openText
    $openButton.Enabled = $false
    $openButton.Size = New-Object System.Drawing.Size(145, 36)
    $openButton.Location = New-Object System.Drawing.Point(28, 116)
    $openButton.add_Click({ Open-SolonCode })
    [void]$TaskbarForm.Controls.Add($openButton)

    $quitButton = New-Object System.Windows.Forms.Button
    $quitButton.Text = $quitText
    $quitButton.Size = New-Object System.Drawing.Size(110, 36)
    $quitButton.Location = New-Object System.Drawing.Point(183, 116)
    $quitButton.add_Click({ Quit-SolonCode })
    [void]$TaskbarForm.Controls.Add($quitButton)

    Write-TrayLog "Native app window initialized: title=$($TaskbarForm.Text), appId=Noear.SolonCode.Web"

    $Icon = New-Object System.Windows.Forms.NotifyIcon
    if (Test-Path -LiteralPath $IconFile -PathType Leaf) {
        $NotifyIconResource = New-Object System.Drawing.Icon($IconFile)
        $Icon.Icon = $NotifyIconResource
    } else {
        $Icon.Icon = [System.Drawing.SystemIcons]::Application
    }
    $Icon.Text = "SolonCode Web"
    $Icon.Visible = $true

    $script:LastOpenAt = [DateTime]::MinValue
    function Open-SolonCode {
        # 仅由明确的任务栏点击/菜单操作调用；不依赖窗口标题或 AppActivate，
        # 避免浏览器标题变化或焦点切换失败时重复创建标签。
        $now = Get-Date
        if (($now - $script:LastOpenAt).TotalSeconds -lt 3) { return }
        $script:LastOpenAt = $now
        try { Start-Process $Url } catch { Write-TrayLog "Could not open browser URL: $($_.Exception.Message)" }
    }

    $TaskbarForm.add_FormClosing({
        param($sender, $eventArgs)
        if (-not $script:TrayExitRequested) {
            $eventArgs.Cancel = $true
            Quit-SolonCode
        }
    })

    function Quit-SolonCode {
        if ($script:TrayExitRequested) { return }
        $script:TrayExitRequested = $true
        try {
            $hostExe = Join-Path $env:SystemRoot "System32\WindowsPowerShell\v1.0\powershell.exe"
            $args = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$Launcher`" stop-shortcut"
            Start-Process -FilePath $hostExe -ArgumentList $args -WindowStyle Hidden | Out-Null
        } catch { }
        $Icon.Visible = $false
        [System.Windows.Forms.Application]::Exit()
    }

    function Show-Win11Popup {
        if ($null -ne $Popup) { try { $Popup.Activate(); return } catch { } }
        $window = New-Object System.Windows.Window
        $window.WindowStyle = [System.Windows.WindowStyle]::None
        $window.ResizeMode = [System.Windows.ResizeMode]::NoResize
        $window.AllowsTransparency = $true
        $window.Background = [System.Windows.Media.Brushes]::Transparent
        $window.ShowInTaskbar = $false
        $window.Topmost = $true
        $window.SizeToContent = [System.Windows.SizeToContent]::WidthAndHeight
        $window.Add_Deactivated({ try { $window.Close() } catch { } })

        $dark = $false
        try {
            $theme = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("Software\Microsoft\Windows\CurrentVersion\Themes\Personalize")
            if ($theme -and [int]$theme.GetValue("AppsUseLightTheme", 1) -eq 0) { $dark = $true }
            if ($theme) { $theme.Close() }
        } catch { }
        $bg = if ($dark) { [System.Windows.Media.Color]::FromRgb(43,43,43) } else { [System.Windows.Media.Color]::FromRgb(250,250,250) }
        $fg = if ($dark) { [System.Windows.Media.Brushes]::White } else { [System.Windows.Media.Brushes]::Black }
        $hover = if ($dark) { [System.Windows.Media.Color]::FromRgb(62,62,62) } else { [System.Windows.Media.Color]::FromRgb(242,242,242) }

        $border = New-Object System.Windows.Controls.Border
        $border.Background = New-Object System.Windows.Media.SolidColorBrush($bg)
        $border.CornerRadius = New-Object System.Windows.CornerRadius(8)
        $border.Padding = New-Object System.Windows.Thickness(6)
        $border.Effect = New-Object System.Windows.Media.Effects.DropShadowEffect
        $border.Effect.BlurRadius = 18
        $border.Effect.ShadowDepth = 4
        $border.Effect.Opacity = 0.25
        $panel = New-Object System.Windows.Controls.StackPanel
        $border.Child = $panel
        foreach ($entry in @(@($openText, $true), @($quitText, $false))) {
            $button = New-Object System.Windows.Controls.Button
            $button.Content = $entry[0]
            $button.FontFamily = New-Object System.Windows.Media.FontFamily("Segoe UI")
            $button.FontSize = 14
            $button.Foreground = $fg
            $button.Background = [System.Windows.Media.Brushes]::Transparent
            $button.BorderThickness = New-Object System.Windows.Thickness(0)
            $button.HorizontalContentAlignment = [System.Windows.HorizontalAlignment]::Left
            $button.Padding = New-Object System.Windows.Thickness(14,10,54,10)
            $button.MinWidth = 190
            $button.Cursor = [System.Windows.Input.Cursors]::Hand
            $button.Tag = $entry[1]
            $button.Add_MouseEnter({ $this.Background = New-Object System.Windows.Media.SolidColorBrush($hover) })
            $button.Add_MouseLeave({ $this.Background = [System.Windows.Media.Brushes]::Transparent })
            $button.Add_Click({ if ([bool]$this.Tag) { Open-SolonCode } else { Quit-SolonCode }; try { $window.Close() } catch { } })
            [void]$panel.Children.Add($button)
        }
        $window.Content = $border
        $window.Left = [System.Windows.SystemParameters]::WorkArea.Right - 215
        $window.Top = [System.Windows.SystemParameters]::WorkArea.Bottom - 125
        $script:Popup = $window
        $window.Add_Closed({ $script:Popup = $null })
        # ShowDialog supplies a WPF dispatcher loop even though the tray host uses
        # the WinForms message loop. The popup closes as soon as it loses focus.
        [void]$window.ShowDialog()
    }

    $Icon.add_DoubleClick({ Open-SolonCode })
    $Icon.add_MouseUp({ if ($_.Button -eq [System.Windows.Forms.MouseButtons]::Right) { Show-Win11Popup } })
    $TaskbarForm.Show()

    # Java 服务退出时自动清理常驻图标。启动和关停期间端口会有短暂不可用，
    # 不能一次探测失败就退出，否则图标只出现一闪；连续失败且 Java 进程已不存在才退出。
    $Timer = New-Object System.Windows.Forms.Timer
    $Timer.Interval = 2500
    $Timer.add_Tick({
        $response = $null
        $healthy = $false
        try {
            $request = [System.Net.HttpWebRequest]::Create("http://127.0.0.1:$Port/web/instance/info")
            $request.Proxy = $null
            $request.Timeout = 1500
            $request.ReadWriteTimeout = 1500
            $response = $request.GetResponse()
            $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
            $body = $reader.ReadToEnd()
            $healthy = $body -match '"product"\s*:\s*"soloncode"'
        } catch { $healthy = $false }
        finally { if ($null -ne $response) { try { $response.Close() } catch { } } }

        if ($healthy) {
            $script:MissedChecks = 0
            if ($null -ne $openButton) { $openButton.Enabled = $true }
            if ($null -ne $headline) { $headline.Text = "SolonCode Web is running" }
            return
        }

        $script:MissedChecks++
        $javaAlive = $false
        try {
            if (Test-Path -LiteralPath $RecordFile -PathType Leaf) {
                $record = [System.IO.File]::ReadAllText($RecordFile)
                $match = [regex]::Match($record, '"pid"\s*:\s*(\d+)')
                if ($match.Success) {
                    $process = Get-Process -Id ([int]$match.Groups[1].Value) -ErrorAction SilentlyContinue
                    $javaAlive = $null -ne $process -and $process.ProcessName -match '^(?i:javaw?)$'
                }
            }
        } catch { }

        # 给服务最多 3 分钟完成首次启动；运行中的服务允许偶发探测失败。
        $withinStartupGrace = ((Get-Date) - $StartedAt).TotalSeconds -lt 180
        if ($null -ne $openButton -and $withinStartupGrace) {
            $openButton.Enabled = $false
            $headline.Text = "Starting SolonCode Web..."
        }
        if (-not $javaAlive -and -not $withinStartupGrace -and $script:MissedChecks -ge 2) {
            [System.Windows.Forms.Application]::Exit()
        }
    })
    $Timer.Start()
    [System.Windows.Forms.Application]::Run()
} catch {
    # Tray affordance is optional; the Web service must continue if Windows UI is unavailable.
    Write-TrayLog "Windows notification-area host failed: $($_.Exception.Message)"
} finally {
    if ($null -ne $Timer) { $Timer.Stop(); $Timer.Dispose() }
    if ($null -ne $Popup) { try { $Popup.Close() } catch { } }
    if ($null -ne $Icon) { $Icon.Visible = $false; $Icon.Dispose() }
    if ($null -ne $TaskbarForm) { $TaskbarForm.Close(); $TaskbarForm.Dispose() }
    if ($null -ne $NotifyIconResource) { $NotifyIconResource.Dispose() }
    if ($null -ne $TaskbarIconResource) { $TaskbarIconResource.Dispose() }
    if ($null -ne $Mutex) { $Mutex.ReleaseMutex(); $Mutex.Dispose() }
}
