#requires -Version 2.0
# =============================================
#  SolonCode Web launcher (Windows PowerShell 2.0-5.1, PowerShell 7)，桌面与开始菜单快捷方式调用它。
#
#  用法：soloncode-web.ps1 [start | stop | stop-shortcut]
#    start（默认）  4808 上已有 SolonCode：只打开浏览器；没有：在后台启动 Web 服务（隐藏控制台，带托盘图标），
#                   服务就绪后由它自己打开浏览器。工作目录是用户主目录，启动时只显示工作区选择面板。
#    stop           停止 4808 上的 SolonCode Web（卸载时用）。
#    stop-shortcut  只停由快捷方式启动的那个（升级安装前用：运行中的 jar 被占用，覆盖会失败；
#                   终端里的 soloncode web、桌面版不动）。返回 0 = 已停止，3 = 没有要停的，1 = 失败。
#
#  Java 的输出写入 .soloncode\web-java-stdout.log / web-java-stderr.log（隐藏控制台）；
#  本脚本的生命周期记录在 .soloncode\web-launcher.log。启动失败时提示查看这三份日志。
#
#  快捷方式以隐藏窗口运行本脚本，错误用对话框提示。Java 的选择与安装版 soloncode 命令一致：
#  .soloncode\jdk，再 PATH 上的 java；都没有时开一个可见窗口运行 jdk.ps1 准备（能看到下载进度）。
# =============================================
param([string]$Command = "start")
$ErrorActionPreference = "Stop"

$Port = 4808
$Url = "http://localhost:$Port/"
$Title = "SolonCode Web"
$BinDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$HomeDir = Split-Path -Parent $BinDir
$JarFile = Join-Path $BinDir "soloncode-cli.jar"
$LogFile = Join-Path $HomeDir "web-launcher.log"
$LockFile = Join-Path $HomeDir "web-launch.lock"
$RecordFile = Join-Path $HomeDir "web-instance-$Port.json"
# 等服务就绪的最长时间（秒）：首次启动要初始化工作区，慢机器可能要半分钟以上
$StartTimeout = 120

function Write-Log([string]$Message) {
    try {
        $line = "[{0}] {1}`r`n" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"), $Message
        [System.IO.File]::AppendAllText($LogFile, $line, (New-Object System.Text.UTF8Encoding($false)))
    } catch { }
}

# 快捷方式以无控制台模式运行；不要显示阻塞式 Win32 MessageBox。
# 启动状态由常驻应用宿主展示，错误详情仅写入日志，避免莫名其妙的确认框。
function Show-Message([string]$Message, [bool]$IsError) {
    if ($IsError) { Write-Log "[Error] $Message" } else { Write-Log $Message }
}

function Open-Url([string]$Target) {
    try { Start-Process $Target; return $true } catch { return $false }
}

# Windows 上连接空闲端口可能要几秒才被拒绝：先查监听表，再发请求
function Test-PortListening([int]$P) {
    try {
        foreach ($endpoint in [System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()) {
            if ($endpoint.Port -eq $P) { return $true }
        }
        return $false
    } catch { return $true }
}

# 端口上是什么："soloncode" | "free"（没有服务在听）| "other"（别的服务或无法确认）
function Get-PortState {
    if (-not (Test-PortListening $Port)) { return "free" }
    $response = $null
    try {
        $request = [System.Net.HttpWebRequest]::Create("http://127.0.0.1:$Port/web/instance/info")
        $request.Proxy = $null
        $request.Timeout = 3000
        $request.ReadWriteTimeout = 3000
        $response = $request.GetResponse()
        $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
        $text = $reader.ReadToEnd()
        if ($text -match '"product"\s*:\s*"soloncode"') { return "soloncode" }
        return "other"
    } catch {
        return "other"
    } finally {
        if ($null -ne $response) { try { $response.Close() } catch { } }
    }
}

function Start-WindowsTrayHost {
    $hostExe = Join-Path $BinDir "SolonCodeWebHost.exe"
    if (-not (Test-Path -LiteralPath $hostExe -PathType Leaf)) {
        Write-Log "Native Windows app host not found: $hostExe"
        return
    }
    try {
        Start-Process -FilePath $hostExe -ArgumentList "--host-only" -WorkingDirectory $BinDir | Out-Null
        Write-Log "Started native Windows app host"
    } catch { Write-Log "Could not start native Windows app host: $($_.Exception.Message)" }
}

function Start-TrayForShortcutProcess {
    try {
        $text = [System.IO.File]::ReadAllText($RecordFile)
        $match = [regex]::Match($text, '"pid"\s*:\s*(\d+)')
        if (-not $match.Success) { return }
        $commandLine = Get-ProcessCommandLine ([int]$match.Groups[1].Value)
        if ($commandLine -and $commandLine.IndexOf("soloncode.tray=true", [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
            Start-WindowsTrayHost
        }
    } catch { Write-Log "Could not inspect active instance for tray host: $($_.Exception.Message)" }
}

# ---------------------------------------------------------------------------
# Java：与安装版 soloncode.ps1 一致，并探测 --enable-native-access。优先 java.exe 配隐藏控制台
# （CreateNoWindow）：CLI 部分按有控制台的方式初始化，与终端里运行一致；javaw 只作后备。
# 不能用 "& java ... 2>&1" 探测（stderr 在 Stop 模式下变成终止错误），用 Process 看退出码。
# ---------------------------------------------------------------------------
function Test-JavaCommand([string]$Exe, [string]$Arguments) {
    try {
        $info = New-Object System.Diagnostics.ProcessStartInfo
        $info.FileName = $Exe
        $info.Arguments = $Arguments
        $info.UseShellExecute = $false
        $info.CreateNoWindow = $true
        $info.RedirectStandardOutput = $true
        $info.RedirectStandardError = $true
        $probe = New-Object System.Diagnostics.Process
        $probe.StartInfo = $info
        if (-not $probe.Start()) { return $false }
        $null = $probe.StandardError.ReadToEnd()
        $null = $probe.StandardOutput.ReadToEnd()
        $probe.WaitForExit()
        $ok = $probe.ExitCode -eq 0
        $probe.Dispose()
        return $ok
    } catch { return $false }
}

function Select-Java([string]$Exe) {
    if (Test-JavaCommand $Exe "--enable-native-access=ALL-UNNAMED -version") {
        $script:JavaExe = $Exe
        $script:NativeAccess = $true
        return $true
    }
    if (Test-JavaCommand $Exe "-version") {
        $script:JavaExe = $Exe
        $script:NativeAccess = $false
        return $true
    }
    return $false
}

function Find-WebJava {
    $script:JavaExe = $null
    $privateBin = Join-Path (Join-Path $HomeDir "jdk") "bin"
    foreach ($name in @("java.exe", "javaw.exe")) {
        $candidate = Join-Path $privateBin $name
        if ((Test-Path -LiteralPath $candidate -PathType Leaf) -and (Select-Java $candidate)) { return $true }
    }
    foreach ($name in @("java", "javaw")) {
        $command = Get-Command $name -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($command -and (Select-Java $command.Definition)) { return $true }
    }
    return $false
}

function Initialize-WebJava {
    if (Find-WebJava) { return $true }
    $jdkScript = Join-Path $BinDir "jdk.ps1"
    if (-not (Test-Path -LiteralPath $jdkScript -PathType Leaf)) {
        Show-Message "Java was not found. Install Java 8 - 25, then open SolonCode Web again." $true
        return $false
    }
    Write-Log "Java not found; running jdk.ps1 ensure in a visible window"
    # 可见窗口：能看到下载进度；结束后窗口自动关闭
    $hostExe = $null
    try { $hostExe = [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName } catch { }
    if (-not $hostExe -or [System.IO.Path]::GetFileNameWithoutExtension($hostExe) -notmatch '^(?i:powershell|pwsh)$') { $hostExe = "powershell.exe" }
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $hostExe
    $info.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$jdkScript`" ensure"
    $info.UseShellExecute = $true
    $process = [System.Diagnostics.Process]::Start($info)
    $process.WaitForExit()
    $code = $process.ExitCode
    $process.Dispose()
    if ($code -eq 0 -and (Find-WebJava)) { return $true }
    Show-Message "Could not prepare Java. Install Java 8 - 25, or run '$jdkScript ensure' in PowerShell." $true
    return $false
}

# ---------------------------------------------------------------------------
# 防重复点击：启动要几秒，这期间再点一次不能再起一个 Java（会抢同一个端口）
# ---------------------------------------------------------------------------
# 锁里记着持有者的进程号：首次启动要下载 Java，可能远超几分钟，不能只按时间判断失效
function Test-LaunchLockStale {
    $age = (Get-Date) - (Get-Item -LiteralPath $LockFile).LastWriteTime
    $holder = 0
    try { [void][int]::TryParse(([System.IO.File]::ReadAllText($LockFile)).Trim(), [ref]$holder) } catch { }
    if ($holder -gt 0) {
        # 持有者已退出（被强杀、断电），或者进程号早已被复用（超过 15 分钟）
        if ($null -eq (Get-Process -Id $holder -ErrorAction SilentlyContinue)) { return $true }
        return $age.TotalMinutes -ge 15
    }
    # 刚建文件还没写进程号的瞬间不算失效
    return $age.TotalMinutes -ge 1
}

function Enter-LaunchLock {
    if ((Test-Path -LiteralPath $LockFile) -and (Test-LaunchLockStale)) {
        Remove-Item -LiteralPath $LockFile -Force -ErrorAction SilentlyContinue
    }
    try {
        $stream = [System.IO.File]::Open($LockFile, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write)
        try {
            $bytes = [System.Text.Encoding]::ASCII.GetBytes([string]$PID)
            $stream.Write($bytes, 0, $bytes.Length)
        } finally { $stream.Close() }
        return $true
    } catch { return $false }
}

function Exit-LaunchLock {
    Remove-Item -LiteralPath $LockFile -Force -ErrorAction SilentlyContinue
}

function ConvertTo-QuotedArgument([string]$Value) {
    if ($Value -notmatch '[\s"]') { return $Value }
    return '"' + ($Value -replace '"', '\"') + '"'
}

function Start-Web {
    [void][System.IO.Directory]::CreateDirectory($HomeDir)
    $state = Get-PortState
    if ($state -eq "soloncode") {
        if (-not (Open-Url $Url)) { Show-Message "SolonCode Web is running. Open $Url in your browser." $false }
        return 0
    }
    if ($state -eq "other") {
        Show-Message "Port $Port is used by another program, so SolonCode Web cannot start. Close that program and try again." $true
        return 1
    }
    if (-not (Enter-LaunchLock)) {
        Write-Log "Another launch is in progress"
        return 0
    }
    try {
        if (-not (Test-Path -LiteralPath $JarFile -PathType Leaf)) {
            Show-Message "SolonCode is not installed completely: $JarFile is missing. Please reinstall." $true
            return 1
        }
        [System.IO.File]::WriteAllText($LogFile, "", (New-Object System.Text.UTF8Encoding($false)))
        Write-Log "Launcher: OS=$([Environment]::OSVersion.VersionString), PowerShell=$($PSVersionTable.PSVersion), installHome=$HomeDir, workingDirectory=$env:USERPROFILE"
        Write-Log "Checking Java and preparing runtime if needed"
        if (-not (Initialize-WebJava)) { return 1 }

        Write-Log "Starting SolonCode Web with $JavaExe"
        # 启动器是新的 powershell.exe 进程，父进程可能同时带 Path/PATH 两个环境键；
        # .NET ProcessStartInfo.Environment 在创建子进程时拒绝忽略大小写的重复键，先规范化为唯一 PATH。
        $pathValue = [string]$env:Path
        $envKeys = @([Environment]::GetEnvironmentVariables().Keys | Where-Object { [string]::Equals([string]$_, "PATH", [StringComparison]::OrdinalIgnoreCase) })
        foreach ($envKey in $envKeys) { Remove-Item -LiteralPath ("Env:" + $envKey) -ErrorAction SilentlyContinue }
        $env:Path = $pathValue
        $javaArgs = @("-Dfile.encoding=UTF-8", "-Djava.awt.headless=false", "-Dsoloncode.tray=true")
        if ($NativeAccess) { $javaArgs += "--enable-native-access=ALL-UNNAMED" }
        $javaArgs += @("-jar", $JarFile, "web")

        $javaStdout = Join-Path $HomeDir "web-java-stdout.log"
        $javaStderr = Join-Path $HomeDir "web-java-stderr.log"
        try { Remove-Item -LiteralPath $javaStdout,$javaStderr -Force -ErrorAction SilentlyContinue } catch { }
        $javaProcessArgs = (@($javaArgs | ForEach-Object { ConvertTo-QuotedArgument $_ }) -join " ")
        # 直接使用 Start-Process 的文件重定向；Java 仍在隐藏窗口运行，
        # 但启动失败时可从日志取得完整异常，而不是只有 exitCode。
        $process = Start-Process -FilePath $JavaExe -ArgumentList $javaProcessArgs -WorkingDirectory $env:USERPROFILE -WindowStyle Hidden -RedirectStandardOutput $javaStdout -RedirectStandardError $javaStderr -PassThru
        Write-Log "Java process started: pid=$($process.Id); waiting up to $StartTimeout seconds for port $Port"

        # 等到服务就绪（浏览器由服务自己打开）；进程提前退出就报错
        for ($waited = 0; $waited -lt $StartTimeout; $waited++) {
            Start-Sleep -Seconds 1
            if ((Get-PortState) -eq "soloncode") {
                Write-Log "SolonCode Web is ready ($($waited + 1)s); application opened the browser"
                return 0
            }
            $process.Refresh()
            if ($process.HasExited) {
                $exitCode = $process.ExitCode
                Write-Log "Java process exited before Web was ready: pid=$($process.Id), exitCode=$exitCode"
                Write-Log "Java stdout: $javaStdout; stderr: $javaStderr"
                Show-Message "SolonCode Web failed to start (exit code $exitCode). Details: $javaStderr (stdout: $javaStdout). Launcher log: $LogFile" $true
                return 1
            }
        }
        Write-Log "Startup timed out after $StartTimeout seconds; Java process pid=$($process.Id), hasExited=$($process.HasExited)"
        Show-Message "SolonCode Web is taking too long to start. Run 'soloncode web' in a terminal to see the details. Log: $LogFile" $true
        return 1
    } finally {
        Exit-LaunchLock
    }
}

# 进程的完整命令行：PowerShell 3+ 用 CIM（PowerShell 7 没有 Get-WmiObject），2.0 用 WMI
function Get-ProcessCommandLine([int]$Id) {
    try { return [string](Get-CimInstance Win32_Process -Filter "ProcessId=$Id" -ErrorAction Stop).CommandLine } catch { }
    try { return [string](Get-WmiObject Win32_Process -Filter "ProcessId=$Id" -ErrorAction Stop).CommandLine } catch { }
    return $null
}

# 任务栏/托盘宿主 SolonCodeWebHost.exe：升级时它占着 exe 文件，覆盖会失败；卸载时它会留下
# 一个没用的任务栏按钮。只停本安装 bin 下的那个（按完整路径核对，不按进程名批量结束）。
function Stop-AppHost {
    $hostExe = [System.IO.Path]::GetFullPath((Join-Path $BinDir "SolonCodeWebHost.exe"))
    $stopped = $false
    foreach ($process in @(Get-Process -Name "SolonCodeWebHost" -ErrorAction SilentlyContinue)) {
        $path = $null
        try { $path = $process.MainModule.FileName } catch { }
        if (-not $path -or -not [string]::Equals([System.IO.Path]::GetFullPath($path), $hostExe, [System.StringComparison]::OrdinalIgnoreCase)) { continue }
        try {
            Stop-Process -Id $process.Id -Force -ErrorAction Stop
            try { $process.WaitForExit(5000) | Out-Null } catch { }
            $stopped = $true
        } catch { Write-Log "Could not stop app host pid=$($process.Id): $($_.Exception.Message)" }
    }
    return $stopped
}

function Stop-Web([bool]$ShortcutOnly) {
    $hostStopped = @(Stop-AppHost)[-1]
    if ((Get-PortState) -ne "soloncode") {
        if ($ShortcutOnly -and $hostStopped) { return 0 }
        if ($ShortcutOnly) { return 3 }
        Write-Host "SolonCode Web is not running on port $Port."
        return 0
    }
    $text = $null
    try { $text = [System.IO.File]::ReadAllText($RecordFile) } catch { }
    $match = [regex]::Match([string]$text, '"pid"\s*:\s*(\d+)')
    if (-not $match.Success) {
        Write-Host "SolonCode Web is running, but its process could not be identified ($RecordFile)."
        return 1
    }
    $processId = [int]$match.Groups[1].Value
    $process = Get-Process -Id $processId -ErrorAction SilentlyContinue
    # 记录里的进程号可能已被别的程序复用：只停 java 进程
    if ($null -eq $process -or $process.ProcessName -notmatch '^(?i:javaw?)$') {
        Write-Host "Process $processId is not SolonCode Web; nothing was stopped."
        return 1
    }
    if ($ShortcutOnly) {
        $commandLine = Get-ProcessCommandLine $processId
        if (-not $commandLine -or $commandLine.IndexOf("soloncode.tray=true", [System.StringComparison]::OrdinalIgnoreCase) -lt 0) { return 3 }
    }
    Stop-Process -Id $processId -Force
    try { $process.WaitForExit(15000) | Out-Null } catch { }
    Write-Host "SolonCode Web stopped."
    return 0
}

try {
    if ($Command -eq "stop") { exit (@(Stop-Web $false)[-1]) }
    if ($Command -eq "stop-shortcut") { exit (@(Stop-Web $true)[-1]) }
    if ($Command -eq "start") { exit (@(Start-Web)[-1]) }
    Write-Host "Usage: soloncode-web.ps1 [start | stop | stop-shortcut]"
    exit 2
} catch {
    # stop 由安装、卸载脚本在终端里调用，弹模态框会卡住它们，只打印
    if ($Command -ne "start") {
        Write-Host "[Error] $($_.Exception.Message)"
        exit 1
    }
    Show-Message "SolonCode Web could not start: $($_.Exception.Message)" $true
    exit 1
}
