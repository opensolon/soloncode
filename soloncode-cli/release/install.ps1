#requires -Version 2.0
# Solon Code Installer for Windows PowerShell 2.0-5.1
# 支持重复安装，保留已有 AGENTS.md
$ErrorActionPreference = "Stop"
# Shared by the installation preflight and the generated launcher. No type resolver.
$LOCAL_JSON_FUNCTIONS = @'
function Initialize-LocalJson {
    if ($PSVersionTable.PSVersion.Major -ge 3) { return }
    if ($script:LocalJsonSerializer) { return }
    try {
        try { [void][System.Reflection.Assembly]::Load("System.Web.Extensions") }
        catch { [void][System.Reflection.Assembly]::LoadWithPartialName("System.Web.Extensions") }
        $script:LocalJsonSerializer = New-Object System.Web.Script.Serialization.JavaScriptSerializer
        $script:LocalJsonSerializer.MaxJsonLength = 65536
        $script:LocalJsonSerializer.RecursionLimit = 32
    } catch {
        throw "PowerShell 2.0 requires System.Web.Extensions (install .NET Framework 3.5 or use a newer Windows PowerShell): $($_.Exception.Message)"
    }
}

function Assert-LocalJson([string]$Json) {
    if (-not $Json -or $Json.Length -gt 65536) { throw "Local JSON is empty or exceeds 65536 characters." }
    # Bound nesting before either parser, ignoring delimiters inside JSON strings.
    $depth = 0
    $quoted = $false
    $escaped = $false
    foreach ($ch in $Json.ToCharArray()) {
        if ($quoted) {
            if ($escaped) { $escaped = $false }
            elseif ($ch -eq '\') { $escaped = $true }
            elseif ($ch -eq '"') { $quoted = $false }
        } elseif ($ch -eq '"') { $quoted = $true }
        elseif ($ch -eq '{' -or $ch -eq '[') {
            $depth++
            if ($depth -gt 32) { throw "Local JSON exceeds nesting limit 32." }
        } elseif ($ch -eq '}' -or $ch -eq ']') { $depth-- }
    }
}

function ConvertFrom-LocalJson([string]$Json) {
    Assert-LocalJson $Json
    Initialize-LocalJson
    if ($PSVersionTable.PSVersion.Major -ge 3) {
        $value = ConvertFrom-Json -InputObject $Json -ErrorAction Stop
    } else {
        $value = $script:LocalJsonSerializer.DeserializeObject($Json)
    }
    # Do not let PowerShell enumerate a dictionary or JSON array into pipeline output.
    return ,$value
}

function ConvertTo-LocalJson($Value) {
    Initialize-LocalJson
    if ($PSVersionTable.PSVersion.Major -ge 3) {
        $json = ConvertTo-Json -InputObject $Value -Compress -Depth 32 -ErrorAction Stop
    } else { $json = $script:LocalJsonSerializer.Serialize($Value) }
    Assert-LocalJson $json
    return $json
}

function Get-JsonField($Value, [string]$Name) {
    if ($null -eq $Value) { return $null }
    if ($Value -is [System.Collections.IDictionary]) { return ,($Value[$Name]) }
    if ($Value -is [System.Management.Automation.PSCustomObject]) {
        $property = $Value.PSObject.Properties[$Name]
        if ($property) { return ,($property.Value) }
        return $null
    }
    throw "Expected a local JSON object."
}
'@
Invoke-Expression $LOCAL_JSON_FUNCTIONS
# PS2 must fail before migration or directory creation if JSON support is absent.
Initialize-LocalJson
Write-Host ""
Write-Host "============================================" -ForegroundColor Cyan
Write-Host "   Solon Code Installer (PowerShell)" -ForegroundColor Cyan
Write-Host "============================================" -ForegroundColor Cyan
Write-Host ""
# =============================================
# 设置源目录和目标目录
# =============================================
# When install.ps1 is executed via Get-Content | Invoke-Expression (from setup.ps1),
# $MyInvocation.MyCommand.Definition doesn't return the correct file path.
# In that case, setup.ps1 sets $env:SOLONCODE_INSTALL_DIR to the correct directory.
if ($env:SOLONCODE_INSTALL_DIR -and (Test-Path -LiteralPath $env:SOLONCODE_INSTALL_DIR)) {
    $SOURCE_DIR = $env:SOLONCODE_INSTALL_DIR
} else {
    $SOURCE_DIR = Split-Path -Parent $MyInvocation.MyCommand.Definition
    if (-not $SOURCE_DIR -or -not (Test-Path -LiteralPath $SOURCE_DIR)) { $SOURCE_DIR = $PWD.Path }
}
$SOURCE_BIN_DIR = Join-Path $SOURCE_DIR "bin"
$SOURCE_SKILLS_DIR = Join-Path $SOURCE_DIR "skills"
$SOURCE_COMMANDS_DIR = Join-Path $SOURCE_DIR "commands"
$TARGET_DIR = Join-Path $env:USERPROFILE ".soloncode"
$TARGET_BIN_DIR = Join-Path $TARGET_DIR "bin"
$TARGET_SKILLS_DIR = Join-Path $TARGET_DIR "skills"
$TARGET_COMMANDS_DIR = Join-Path $TARGET_DIR "commands"
$TARGET_AGENTS = Join-Path $TARGET_DIR "AGENTS.md"
$OLD_TARGET_AGENTS = Join-Path $TARGET_BIN_DIR "AGENTS.md"
# =============================================
# Java 运行环境由 bin\jdk.ps1 负责（检测、复制安装包旁的 jdk、下载 Java 到 .soloncode\jdk）。
# 这里只预检一下，真正准备放在 [6/6]：文件先装好，Java 失败也不影响安装。
# 另起 PowerShell 进程按文件执行：setup.ps1 把本脚本读成文本执行，直接 "& jdk.ps1" 会受执行策略限制。
# 子进程共用当前控制台（进度条直接显示），只取返回码。
# =============================================
# 另起 PowerShell 进程按文件运行 bin 下的辅助脚本（jdk.ps1 / shortcut.ps1 / soloncode-web.ps1），返回退出码
function Invoke-HelperScript([string]$Script, [string]$Arguments) {
    $hostExe = $null
    try { $hostExe = [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName } catch { }
    if (-not $hostExe -or [System.IO.Path]::GetFileNameWithoutExtension($hostExe) -notmatch '^(?i:powershell|pwsh)$') { $hostExe = "powershell.exe" }
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $hostExe
    $info.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$Script`" $Arguments"
    $info.UseShellExecute = $false
    $process = [System.Diagnostics.Process]::Start($info)
    $process.WaitForExit()
    $code = $process.ExitCode
    $process.Dispose()
    return $code
}
function Invoke-JdkScript([string]$Mode) {
    $jdkScript = Join-Path $SOURCE_BIN_DIR "jdk.ps1"
    if (-not (Test-Path -LiteralPath $jdkScript -PathType Leaf)) {
        Write-Host "      [Warn] $jdkScript not found; Java will not be set up by this installer" -ForegroundColor Yellow
        return 1
    }
    return (@(Invoke-HelperScript $jdkScript $Mode)[-1])
}
Write-Host "[Pre-check] Verifying Java installation..." -ForegroundColor Yellow
if (@(Invoke-JdkScript "check")[-1] -ne 0) {
    Write-Host "      SolonCode will still be installed; Java is checked again in step 6." -ForegroundColor Gray
}
Write-Host ""
# =============================================
# 检查源目录是否存在
# =============================================
if (-not (Test-Path -LiteralPath $SOURCE_BIN_DIR)) {
    Write-Host "[Error] Source bin directory not found: $SOURCE_BIN_DIR" -ForegroundColor Red
    if ($env:SOLONCODE_SETUP) { throw "Source bin directory not found: $SOURCE_BIN_DIR" }
    Read-Host "Press Enter to exit"
    exit 1
}
$sourceJar = Join-Path $SOURCE_BIN_DIR "soloncode-cli.jar"
if (-not (Test-Path -LiteralPath $sourceJar -PathType Leaf)) { throw "Source jar not found: $sourceJar" }
$sourceRoot = [System.IO.Path]::GetFullPath((Resolve-Path -LiteralPath $SOURCE_DIR).Path).TrimEnd('\', '/')
$targetRoot = [System.IO.Path]::GetFullPath($TARGET_DIR).TrimEnd('\', '/')
if ([string]::Equals($sourceRoot, $targetRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "Installation source and target must be different directories: $SOURCE_DIR"
}
# =============================================
# [1/6] 保留已有的 AGENTS.md，并迁移旧版本文件
# =============================================
Write-Host "[1/6] Checking for existing AGENTS.md..." -ForegroundColor Yellow

# 迁移旧版本的 AGENTS.md（从 bin/ 目录移动到根目录）
if ((Test-Path -LiteralPath $OLD_TARGET_AGENTS) -and -not (Test-Path -LiteralPath $TARGET_AGENTS)) {
    Move-Item -LiteralPath $OLD_TARGET_AGENTS -Destination $TARGET_AGENTS -Force
    Write-Host "      Migrated AGENTS.md from bin/ to root directory" -ForegroundColor Gray
}

# 已有文件始终留在原位，不先覆盖再恢复
if (Test-Path -LiteralPath $TARGET_AGENTS) {
    Write-Host "      Found existing AGENTS.md (will be preserved)" -ForegroundColor Gray
} else {
    Write-Host "      No existing AGENTS.md found" -ForegroundColor Gray
}
# =============================================
# [2/6] 创建目标目录结构
# =============================================
Write-Host ""
Write-Host "[2/6] Preparing target directory: $TARGET_DIR" -ForegroundColor Yellow
# Directory.CreateDirectory treats brackets literally (New-Item has no LiteralPath).
[void][System.IO.Directory]::CreateDirectory($TARGET_DIR)
[void][System.IO.Directory]::CreateDirectory($TARGET_BIN_DIR)
[void][System.IO.Directory]::CreateDirectory($TARGET_SKILLS_DIR)
[void][System.IO.Directory]::CreateDirectory($TARGET_COMMANDS_DIR)
Write-Host "      Created directory structure" -ForegroundColor Gray
# 快捷方式启动的 SolonCode Web 在后台运行，用户往往忘了它还开着：运行中的 jar 被占用，
# 覆盖会失败、安装停在一半。先停掉。用已安装的旧脚本（它知道自己的记录在哪）；
# 只停快捷方式启动的，终端里的、桌面版的不动。
$WEB_STOPPED_FOR_UPDATE = $false
$installedWebScript = Join-Path $TARGET_BIN_DIR "soloncode-web.ps1"
if (Test-Path -LiteralPath $installedWebScript -PathType Leaf) {
    $webStopCode = 1
    try { $webStopCode = @(Invoke-HelperScript $installedWebScript "stop-shortcut")[-1] } catch { }
    if ($webStopCode -eq 0) {
        $WEB_STOPPED_FOR_UPDATE = $true
        Write-Host "      Stopped the running SolonCode Web for the update" -ForegroundColor Gray
    } elseif ($webStopCode -ne 3) {
        Write-Host "      [Warn] Could not stop the running SolonCode Web; quit it from its tray icon if copying fails" -ForegroundColor Yellow
    }
}
# 任务栏/托盘宿主 SolonCodeWebHost.exe 运行时文件被占用，覆盖会失败。旧版 soloncode-web.ps1 不会停它，
# 这里再停一次：只停本安装 bin 下的那个（按完整路径核对）。
$installedHost = [System.IO.Path]::GetFullPath((Join-Path $TARGET_BIN_DIR "SolonCodeWebHost.exe"))
foreach ($hostProcess in @(Get-Process -Name "SolonCodeWebHost" -ErrorAction SilentlyContinue)) {
    $hostPath = $null
    try { $hostPath = $hostProcess.MainModule.FileName } catch { }
    if (-not $hostPath -or -not [string]::Equals([System.IO.Path]::GetFullPath($hostPath), $installedHost, [System.StringComparison]::OrdinalIgnoreCase)) { continue }
    try {
        Stop-Process -Id $hostProcess.Id -Force -ErrorAction Stop
        try { $hostProcess.WaitForExit(5000) | Out-Null } catch { }
        Write-Host "      Closed the SolonCode Web taskbar host for the update" -ForegroundColor Gray
    } catch {
        Write-Host "      [Warn] Could not close SolonCodeWebHost.exe; quit it from its tray icon if copying fails" -ForegroundColor Yellow
    }
}
# =============================================
# [3/6] 复制文件
# =============================================
Write-Host ""
Write-Host "[3/6] Copying files to target directory..." -ForegroundColor Yellow
# 复制 bin 目录内容
Get-ChildItem -LiteralPath $SOURCE_BIN_DIR -Force | Where-Object { $_.Name -ne "AGENTS.md" } | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination $TARGET_BIN_DIR -Recurse -Force
}
Write-Host "      Copied bin/ directory" -ForegroundColor Gray

# 复制 skills 目录（仅同名目录替换，保留用户自行安装的 skill）
if (Test-Path -LiteralPath $SOURCE_SKILLS_DIR -PathType Container) {
    # 仅遍历安装包自带的 skill 子目录，逐个替换同名目录
    Get-ChildItem -LiteralPath $SOURCE_SKILLS_DIR -Force | Where-Object { $_.PSIsContainer } | ForEach-Object {
        $skillName = $_.Name
        $targetSkillPath = Join-Path $TARGET_SKILLS_DIR $skillName
        # 删除目标中的同名 skill 目录后再复制（不影响其他用户 skill）
        if (Test-Path -LiteralPath $targetSkillPath) {
            Remove-Item -LiteralPath $targetSkillPath -Recurse -Force
        }
        Copy-Item -LiteralPath $_.FullName -Destination $targetSkillPath -Recurse -Force
        Write-Host "      Updated skill: $skillName" -ForegroundColor Gray
    }
} else {
    Write-Host "      No skills/ directory to copy" -ForegroundColor Gray
}

# 复制 commands 目录（仅替换安装包自带的同名命令文件，保留用户自建命令）
if (Test-Path -LiteralPath $SOURCE_COMMANDS_DIR -PathType Container) {
    $sourceCommandsRoot = (Resolve-Path -LiteralPath $SOURCE_COMMANDS_DIR).Path
    Get-ChildItem -LiteralPath $SOURCE_COMMANDS_DIR -Recurse -Force | Where-Object { -not $_.PSIsContainer } | ForEach-Object {
        $relativeCommandPath = $_.FullName.Substring($sourceCommandsRoot.Length + 1)
        $targetCommandPath = Join-Path $TARGET_COMMANDS_DIR $relativeCommandPath
        $targetCommandParent = Split-Path -Parent $targetCommandPath

        [void][System.IO.Directory]::CreateDirectory($targetCommandParent)
        if (Test-Path -LiteralPath $targetCommandPath -PathType Container) {
            throw "Command target is a directory: $targetCommandPath"
        }

        Copy-Item -LiteralPath $_.FullName -Destination $targetCommandPath -Force
        Write-Host "      Updated command: $relativeCommandPath" -ForegroundColor Gray
    }
} else {
    Write-Host "      No commands/ directory to copy" -ForegroundColor Gray
}

# 清理旧版安装包自带的 commands/memory.md：/memory 已改为记忆扩展的内置命令（按启用的记忆目录生成正文）。
# 只删与旧版自带内容一致的（没改过）；改过的保留并提示——内置命令先注册，同名的 md 命令不会生效
$legacyMemoryCommand = Join-Path $TARGET_COMMANDS_DIR "memory.md"
if (Test-Path -LiteralPath $legacyMemoryCommand -PathType Leaf) {
    $legacyText = [System.IO.File]::ReadAllText($legacyMemoryCommand).Replace("`r", "")
    $legacySha = [System.Security.Cryptography.SHA256]::Create()
    $legacyHash = ([System.BitConverter]::ToString($legacySha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($legacyText)))).Replace("-", "").ToLowerInvariant()
    $legacyShipped = @(
        "68da8da0e3a43c111abfa0819ccb5625b57fb4170fc97024083b2c3fe4dd0abe",
        "28ba68d669b81ace8057494fd8f351e0ef5a186d80755d55a05eef0c2c294864"
    )
    if ($legacyShipped -contains $legacyHash) {
        Remove-Item -LiteralPath $legacyMemoryCommand -Force
        Write-Host "      Removed legacy command: memory.md (/memory is now built in)" -ForegroundColor Gray
    } else {
        Write-Host "      [Note] commands/memory.md was customized and is kept, but the built-in /memory takes precedence; rename it to keep using it" -ForegroundColor Yellow
    }
}
Write-Host "      Files copied successfully" -ForegroundColor Green
# =============================================
# [4/6] 清理旧位置并检查 jar 文件
# =============================================
Write-Host ""
Write-Host "[4/6] Finalizing installation..." -ForegroundColor Yellow

# 清理旧位置的 AGENTS.md（如果还存在）
if (Test-Path -LiteralPath $OLD_TARGET_AGENTS) {
    Remove-Item -LiteralPath $OLD_TARGET_AGENTS -Force
}
# 检查 jar 文件是否存在
$JAR_FILE = Join-Path $TARGET_BIN_DIR "soloncode-cli.jar"
if (-not (Test-Path -LiteralPath $JAR_FILE)) {
    Write-Host ""
    Write-Host "[Error] soloncode-cli.jar not found in $TARGET_BIN_DIR" -ForegroundColor Red
    if ($env:SOLONCODE_SETUP) { throw "soloncode-cli.jar not found in $TARGET_BIN_DIR" }
    Read-Host "Press Enter to exit"
    exit 1
}
Write-Host "      Found soloncode-cli.jar" -ForegroundColor Gray
# =============================================
# [5/6] 创建启动脚本并配置 PATH
# =============================================
Write-Host ""
Write-Host "[5/6] Setting up 'soloncode' command..." -ForegroundColor Yellow
# 创建 PowerShell 启动脚本 (soloncode.ps1)
$LAUNCHER_PS1 = Join-Path $TARGET_BIN_DIR "soloncode.ps1"
$LAUNCHER_CONTENT = @'
#requires -Version 2.0
# Solon Code CLI Launcher for PowerShell. Web 先判断端口，再决定是否启动 Java。
# Keep CLI flags (including PowerShell common parameter names) untouched.
$RestArgs = @($args)
'@ + "`r`n" + $LOCAL_JSON_FUNCTIONS + "`r`n" + @'
$JarDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$JarFile = Join-Path $JarDir "soloncode-cli.jar"
if (-not (Test-Path -LiteralPath $JarFile)) { throw "soloncode-cli.jar not found: $JarFile" }
# Java for SolonCode: ..\jdk next to bin (copied or downloaded by the installer) first, then the java
# on PATH; when neither works, jdk.ps1 in this folder sets one up. Only used to launch SolonCode:
# JAVA_HOME/PATH are left untouched so commands run for the user (mvn etc.) are unaffected.
$PrivateJava = Join-Path (Join-Path (Join-Path (Split-Path -Parent $JarDir) "jdk") "bin") "java.exe"

function Invoke-LocalJson([string]$Uri, [int]$TimeoutMs, [string]$Token, [byte[]]$Body) {
    $request = [System.Net.HttpWebRequest]::Create($Uri)
    $request.Proxy = $null
    $request.AllowAutoRedirect = $false
    $request.Timeout = $TimeoutMs
    $request.ReadWriteTimeout = $TimeoutMs
    $response = $null
    $reader = $null
    try {
        if ($null -ne $Body) {
            $request.Method = "POST"
            $request.ContentType = "application/json; charset=utf-8"
            $request.Headers["X-Soloncode-Attach-Token"] = $Token
            $request.ContentLength = $Body.Length
            $stream = $request.GetRequestStream()
            try { $stream.Write($Body, 0, $Body.Length) } finally { $stream.Close() }
        }
        $response = $request.GetResponse()
        if ([int]$response.StatusCode -ne 200) { throw "Unexpected HTTP status: $($response.StatusCode)" }
        $reader = New-Object System.IO.StreamReader($response.GetResponseStream(), [System.Text.Encoding]::UTF8)
        $text = New-Object System.Text.StringBuilder
        $buffer = New-Object char[] 4096
        while (($count = $reader.Read($buffer, 0, $buffer.Length)) -gt 0) {
            if ($text.Length + $count -gt 65536) { throw "Local JSON response exceeds 65536 characters." }
            [void]$text.Append($buffer, 0, $count)
        }
        return ,(ConvertFrom-LocalJson ($text.ToString()))
    } catch {
        $errorResponse = $_.Exception
        while ($errorResponse) {
            if ($errorResponse -is [System.Net.WebException] -and $errorResponse.Response) { $errorResponse.Response.Close() }
            $errorResponse = $errorResponse.InnerException
        }
        throw
    } finally {
        if ($reader) { $reader.Close() }
        if ($response) { $response.Close() }
        $request.Abort()
    }
}

function Test-LocalPort([int]$Port) {
    # Windows can take seconds to refuse a connection even on an idle loopback port.
    # Query the IPv4/IPv6 listener table instead of treating a short TCP timeout as busy.
    # This API is available on .NET 2.0 / PS2. Query failures must stop the launcher.
    try {
        $properties = [System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties()
        $listeners = $properties.GetActiveTcpListeners()
    } catch {
        throw "Could not query TCP listeners for port $Port; refusing to start another instance: $($_.Exception.Message)"
    }
    foreach ($endpoint in $listeners) {
        if ($endpoint.Port -eq $Port) { return $true }
    }
    return $false
}

function Open-ExistingWeb([int]$Port, [string]$Path) {
    if (-not (Test-LocalPort $Port)) { return $false }
    # Only a live instance handoff requires JSON support at launcher runtime.
    Initialize-LocalJson
    $wait = New-Object System.Diagnostics.Stopwatch
    while ($true) {
        try { $info = Invoke-LocalJson -Uri "http://localhost:$Port/web/instance/info" -TimeoutMs 2000 }
        catch { throw "Could not verify SolonCode on port $Port; refusing to start another instance: $($_.Exception.Message)" }
        $data = Get-JsonField $info "data"
        if ($null -eq $data) { $data = $info }
        $product = Get-JsonField $data "product"
        $protocol = Get-JsonField $data "protocol"
        $attachSupported = Get-JsonField $data "attachSupported"
        $numericProtocol = $protocol -is [int] -or $protocol -is [long] -or $protocol -is [decimal] -or $protocol -is [double]
        if ($product -isnot [string] -or $product -ne "soloncode") {
            throw "Port $Port is occupied by another service, not SolonCode."
        }
        if (-not $numericProtocol -or $protocol -ne 1) {
            throw "SolonCode on port $Port uses an incompatible handoff protocol."
        }
        if ($attachSupported -isnot [bool]) { throw "SolonCode returned an invalid handoff capability." }
        if ($attachSupported) { break }
        if (-not $wait.IsRunning) {
            $wait.Start()
            Write-Host "SolonCode is not ready yet. Waiting..."
        }
        if ($wait.ElapsedMilliseconds -ge 10000) {
            throw "SolonCode is still not ready after 10 seconds. Please retry shortly; no new instance was started."
        }
        Start-Sleep -Milliseconds 1000
    }
    $record = Join-Path (Join-Path $env:USERPROFILE ".soloncode") "web-instance-$Port.json"
    if (-not (Test-Path -LiteralPath $record)) { throw "SolonCode is already running on port $Port, but its local handoff record is unavailable." }
    $recordData = ConvertFrom-LocalJson ([System.IO.File]::ReadAllText($record, [System.Text.Encoding]::UTF8))
    $token = Get-JsonField $recordData "token"
    if ($token -isnot [string] -or -not $token.Trim()) { throw "SolonCode handoff record contains no token." }
    $payload = [System.Text.Encoding]::UTF8.GetBytes((ConvertTo-LocalJson @{ path = $Path }))
    Write-Host "Using the running SolonCode instance on port $Port"
    Write-Host "Opening workspace: $Path"
    try { $result = Invoke-LocalJson -Uri "http://localhost:$Port/web/instance/attach" -TimeoutMs 10000 -Token $token -Body $payload }
    catch {
        # A timed-out request may still be initializing the workspace on the server.
        $cause = $_.Exception
        while ($cause) {
            if ($cause -is [System.Net.WebException] -and $cause.Status -eq [System.Net.WebExceptionStatus]::Timeout) {
                throw "Opening the workspace timed out; the result is not confirmed. Please retry shortly."
            }
            $cause = $cause.InnerException
        }
        throw "Could not open the current directory in the existing SolonCode instance: $($_.Exception.Message)"
    }
    $resultData = Get-JsonField $result "data"
    $workspaceId = Get-JsonField $resultData "workspaceId"
    if ($null -eq $workspaceId) { $workspaceId = Get-JsonField $result "workspaceId" }
    if ($workspaceId -isnot [string] -or -not $workspaceId.Trim()) { throw "Existing SolonCode returned no workspace id." }
    $url = "http://localhost:$Port/?workspaceId=$([Uri]::EscapeDataString([string]$workspaceId))"
    Write-Host "URL: $url"
    try {
        Start-Process $url -ErrorAction Stop
        Write-Host "Browser launch requested."
    }
    catch { Write-Host "Could not launch the browser. Open this URL manually: $url" }
    return $true
}

$helpRequested = @($RestArgs | Where-Object { @("--help", "-h", "-?", "/?") -contains $_ }).Count -gt 0
if (-not $helpRequested -and $RestArgs.Count -gt 0 -and $RestArgs[0] -eq "web") {
    $port = 4808
    $validPort = $RestArgs.Count -le 1 -or [int]::TryParse([string]$RestArgs[1], [ref]$port)
    if ($validPort -and $port -gt 0 -and $port -le 65535) {
        if (Open-ExistingWeb $port ((Get-Location).Path)) { exit 0 }
        Write-Host "Starting SolonCode..."
        Write-Host "Keep this terminal open. Press Ctrl+C to stop."
    }
}

try { $OutputEncoding = [System.Text.Encoding]::UTF8; [Console]::OutputEncoding = [System.Text.Encoding]::UTF8; [Console]::InputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$JavaArgs = @("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Dstdin.encoding=UTF-8")
# JDK 24+ reports System.load as a restricted method (jansi loads a native library) and
# prints four "restricted method" WARNING lines. --enable-native-access=ALL-UNNAMED
# silences them. Flag name and value are identical on JDK 17/21/24/25; on 17/21 it is
# accepted as a no-op (JEP 472 only warns from 24 on). JDK 16 and older (incl. 8/11)
# reject ALL-UNNAMED as an unknown option and refuse to start, hence a one-shot probe
# instead of guessing the version.
#
# The probe must not go through the PowerShell pipeline: "& java ... 2>&1" turns every
# stderr line of a native command into an error record, and with
# $ErrorActionPreference = "Stop" (or $PSNativeCommandUseErrorActionPreference = $true
# on PowerShell 7) that records are terminating. The previous catch{} then swallowed the
# error and the flag was silently dropped, so JDK 24+ kept printing the warnings.
# System.Diagnostics.Process has neither problem and works on PowerShell 2.0 as well.
function Test-JavaCommand([string]$Exe, [string]$Arguments) {
    try {
        $probeInfo = New-Object System.Diagnostics.ProcessStartInfo
        $probeInfo.FileName = $Exe
        $probeInfo.Arguments = $Arguments
        $probeInfo.UseShellExecute = $false
        $probeInfo.CreateNoWindow = $true
        $probeInfo.RedirectStandardOutput = $true
        $probeInfo.RedirectStandardError = $true
        $probe = New-Object System.Diagnostics.Process
        $probe.StartInfo = $probeInfo
        if (-not $probe.Start()) { return $false }
        # -version writes to stderr; both streams stay tiny, so reading them in order is safe.
        $null = $probe.StandardError.ReadToEnd()
        $null = $probe.StandardOutput.ReadToEnd()
        $probe.WaitForExit()
        $ok = $probe.ExitCode -eq 0
        $probe.Dispose()
        return $ok
    } catch { return $false }
}
# The probe also proves the java runs, so a normal start costs only this one extra run.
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
function Find-LauncherJava {
    $script:JavaExe = $null
    if (Test-Path -LiteralPath $PrivateJava -PathType Leaf) {
        if (Select-Java $PrivateJava) { return $true }
        # Damaged, wrong architecture, ...: try the next one.
        Write-Host "[Warn] $PrivateJava cannot be executed, ignoring it." -ForegroundColor Yellow
    }
    $pathJava = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($pathJava -and (Select-Java $pathJava.Definition)) { return $true }
    return $false
}
$JavaExe = $null
$NativeAccess = $false
if (-not (Find-LauncherJava)) {
    $JdkScript = Join-Path $JarDir "jdk.ps1"
    if (Test-Path -LiteralPath $JdkScript -PathType Leaf) {
        Write-Host "Java was not found. Preparing a Java runtime in $(Join-Path (Split-Path -Parent $JarDir) 'jdk') ..."
        # A separate process sharing this console: the progress bar and prompt show directly.
        $hostExe = $null
        try { $hostExe = [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName } catch { }
        if (-not $hostExe -or [System.IO.Path]::GetFileNameWithoutExtension($hostExe) -notmatch '^(?i:powershell|pwsh)$') { $hostExe = "powershell.exe" }
        $jdkInfo = New-Object System.Diagnostics.ProcessStartInfo
        $jdkInfo.FileName = $hostExe
        $jdkInfo.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$JdkScript`" ensure"
        $jdkInfo.UseShellExecute = $false
        $jdkProcess = [System.Diagnostics.Process]::Start($jdkInfo)
        $jdkProcess.WaitForExit()
        if ($jdkProcess.ExitCode -eq 0) { $null = Find-LauncherJava }
    }
}
if (-not $JavaExe) {
    Write-Host "[Error] Java not found. Run '$(Join-Path $JarDir 'jdk.ps1') ensure' to download Java, or install Java 8 - 25." -ForegroundColor Red
    exit 1
}
if ($NativeAccess) { $JavaArgs += "--enable-native-access=ALL-UNNAMED" }
& $JavaExe @JavaArgs -jar $JarFile @RestArgs
exit $LASTEXITCODE
'@
$utf8Bom = New-Object System.Text.UTF8Encoding($true)
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$ps1Text = ($LAUNCHER_CONTENT -replace "`r`n", "`n").TrimEnd([char[]]"`r`n") -replace "`n", "`r`n"
[System.IO.File]::WriteAllText($LAUNCHER_PS1, $ps1Text + "`r`n", $utf8Bom)
Write-Host "      Created: soloncode.ps1" -ForegroundColor Gray
# 创建 CMD/.bat 启动脚本 (soloncode.bat)
$LAUNCHER_BAT = Join-Path $TARGET_BIN_DIR "soloncode.bat"
$LAUNCHER_BAT_CONTENT = @'
@echo off
rem Delegate to the shared PowerShell launcher.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0soloncode.ps1" %*
exit /b %ERRORLEVEL%
'@
$batText = ($LAUNCHER_BAT_CONTENT -replace "`r`n", "`n").TrimEnd([char[]]"`r`n") -replace "`n", "`r`n"
[System.IO.File]::WriteAllText($LAUNCHER_BAT, $batText + "`r`n", [System.Text.Encoding]::ASCII)
Write-Host "      Created: soloncode.bat" -ForegroundColor Gray
# 创建 Git Bash 启动脚本 (soloncode)
$LAUNCHER_SH = Join-Path $TARGET_BIN_DIR "soloncode"
$LAUNCHER_SH_CONTENT = @'
#!/bin/bash
# Git Bash 使用同一份 PowerShell 启动逻辑，避免与 CMD/PowerShell 分叉。
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
exec powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$SCRIPT_DIR/soloncode.ps1" "$@"
'@
$bashText = ($LAUNCHER_SH_CONTENT -replace "`r`n", "`n").TrimEnd([char[]]"`r`n") + "`n"
[System.IO.File]::WriteAllText($LAUNCHER_SH, $bashText, $utf8NoBom)
Write-Host "      Created: soloncode (for Git Bash)" -ForegroundColor Gray
# =============================================
# [6/6] 确保 Java 运行环境（失败只告警：SolonCode 已装好，可重跑安装或手动装 Java）
# =============================================
Write-Host ""
Write-Host "[6/6] Checking Java runtime..." -ForegroundColor Yellow
$javaVersion = $null
if (@(Invoke-JdkScript "ensure")[-1] -eq 0) {
    # 与启动器的选择顺序一致：先 .soloncode\jdk，再 PATH 上的 java
    $privateJava = Join-Path (Join-Path (Join-Path $TARGET_DIR "jdk") "bin") "java.exe"
    if (Test-Path -LiteralPath $privateJava -PathType Leaf) { $javaVersion = $privateJava }
    else {
        $pathJava = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($pathJava) { $javaVersion = $pathJava.Definition }
    }
}
# =============================================
# 桌面与开始菜单快捷方式 "SolonCode Web"（失败只告警）。SOLONCODE_SHORTCUT=skip 不创建
# 与 jdk.ps1 一样另起进程按文件执行（本脚本可能被 setup.ps1 读成文本执行）
# =============================================
Write-Host ""
Write-Host "Creating 'SolonCode Web' shortcuts..." -ForegroundColor Yellow
$SHORTCUT_CREATED = $false
$shortcutScript = Join-Path $TARGET_BIN_DIR "shortcut.ps1"
if ($env:SOLONCODE_SHORTCUT -eq "skip") {
    Write-Host "      Skipped (SOLONCODE_SHORTCUT=skip)" -ForegroundColor Gray
} elseif (Test-Path -LiteralPath $shortcutScript -PathType Leaf) {
    try {
        $SHORTCUT_CREATED = @(Invoke-HelperScript $shortcutScript "create")[-1] -eq 0
    } catch {
        Write-Host "      [Warn] $($_.Exception.Message)" -ForegroundColor Yellow
    }
    if (-not $SHORTCUT_CREATED) {
        Write-Host "      [Warn] Shortcuts were not fully created; run 'soloncode web' instead" -ForegroundColor Yellow
    }
}
# =============================================
# 配置 PATH 环境变量
# =============================================
Write-Host ""
Write-Host "Configuring PATH..." -ForegroundColor Yellow
# Read the raw value and preserve its registry type and unrelated entries.
$USER_ENV = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("Environment", $true)
try {
    if ($null -eq $USER_ENV) {
        $USER_ENV = [Microsoft.Win32.Registry]::CurrentUser.CreateSubKey("Environment")
    }
    $USER_PATH = $USER_ENV.GetValue("Path", $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
    $PATH_KIND = [Microsoft.Win32.RegistryValueKind]::String
    if ($null -ne $USER_PATH) {
        $PATH_KIND = $USER_ENV.GetValueKind("Path")
        if ($PATH_KIND -ne [Microsoft.Win32.RegistryValueKind]::String -and
                $PATH_KIND -ne [Microsoft.Win32.RegistryValueKind]::ExpandString) {
            throw "User PATH is not a string value; refusing to rewrite it."
        }
    }
    # 检查是否已在 PATH 中（仅比较完整项）
    $pathContainsTarget = @($USER_PATH -split ';' | Where-Object {
        [string]::Equals($_, $TARGET_BIN_DIR, [System.StringComparison]::OrdinalIgnoreCase)
    }).Count -gt 0
    if ($pathContainsTarget) {
        Write-Host "      Already in user PATH" -ForegroundColor Gray
    } else {
        # 添加到用户 PATH
        $NEW_PATH = if ($USER_PATH) { "$USER_PATH;$TARGET_BIN_DIR" } else { $TARGET_BIN_DIR }
        $USER_ENV.SetValue("Path", $NEW_PATH, $PATH_KIND)
        $USER_ENV.Flush()
        Write-Host "      Added to user PATH" -ForegroundColor Green
    }
} finally {
    if ($null -ne $USER_ENV) {
        $USER_ENV.Close()
    }
}
# 直接写注册表不会通知其他程序：Explorer 会一直沿用旧环境，从开始菜单、任务栏、
# 资源管理器新开的终端都找不到 soloncode，直到注销重登。[Environment]::SetEnvironmentVariable
# 会自动广播 WM_SETTINGCHANGE，但会把 REG_EXPAND_SZ 改写成 REG_SZ，所以这里自己补发。
# PATH 已存在时也发，重装即可修复旧版本留下的未生效状态；通知失败不影响安装。
$PATH_NOTIFIED = $false
try {
    if (-not ("SolonCodeInstaller.NativeMethods" -as [type])) {
        Add-Type -Namespace SolonCodeInstaller -Name NativeMethods -MemberDefinition @'
[DllImport("user32.dll", CharSet = CharSet.Unicode)]
public static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint Msg, UIntPtr wParam, string lParam, uint fuFlags, uint uTimeout, out UIntPtr lpdwResult);
'@
    }
    $notifyResult = [UIntPtr]::Zero
    # HWND_BROADCAST=0xffff, WM_SETTINGCHANGE=0x1a, SMTO_ABORTIFHUNG=2 (skip hung windows), 5s timeout.
    [void][SolonCodeInstaller.NativeMethods]::SendMessageTimeout([IntPtr]0xffff, 0x1a, [UIntPtr]::Zero, "Environment", 2, 5000, [ref]$notifyResult)
    $PATH_NOTIFIED = $true
    Write-Host "      Notified Windows of the PATH change" -ForegroundColor Gray
} catch {
    Write-Host "      [Warn] Could not notify Windows of the PATH change: $($_.Exception.Message)" -ForegroundColor Yellow
}
# =============================================
# 完成
# =============================================
Write-Host ""
Write-Host "============================================" -ForegroundColor Green
Write-Host "   Installation Complete!" -ForegroundColor Green
Write-Host "============================================" -ForegroundColor Green
Write-Host ""
Write-Host "  Install path: $TARGET_DIR" -ForegroundColor White
if ($WEB_STOPPED_FOR_UPDATE) {
    Write-Host "  SolonCode Web was stopped for the update; open it again from its shortcut." -ForegroundColor Yellow
}
if ($SHORTCUT_CREATED) {
    Write-Host "  Shortcut:     'SolonCode Web' on the desktop and in the Start menu" -ForegroundColor White
}
if ($javaVersion) {
    Write-Host "  Java runtime: $javaVersion" -ForegroundColor White
} else {
    Write-Host "  Java runtime: not available - install Java 8 - 25 (or run bin\jdk.ps1 ensure) before running soloncode" -ForegroundColor Yellow
}
Write-Host ""
Write-Host "  Usage:" -ForegroundColor Cyan
if ($PATH_NOTIFIED) {
    Write-Host "    1. Open a new terminal (restart VS Code, IDEs or terminal apps that were already open)"
} else {
    Write-Host "    1. Sign out and back in so all new terminals receive the updated PATH"
}
Write-Host "    2. Run: 'soloncode cli' or 'soloncode web'"
Write-Host ""
Write-Host "  Directory structure:" -ForegroundColor Cyan
Write-Host "    $env:USERPROFILE\.soloncode\"
Write-Host "    +-- AGENTS.md       (optional, written by you; preserved)"
Write-Host "    +-- bin/            (executables)"
Write-Host "    |   +-- soloncode-cli.jar"
Write-Host "    |   +-- soloncode.ps1   (PowerShell launcher)"
Write-Host "    |   +-- soloncode.bat   (CMD launcher)"
Write-Host "    |   +-- soloncode       (Git Bash launcher)"
Write-Host "    |   +-- jdk.ps1         (check / set up Java: jdk.ps1 ensure)"
Write-Host "    |   +-- soloncode-web.ps1 (used by the 'SolonCode Web' shortcut; 'stop' to quit)"
Write-Host "    |   +-- uninstall.ps1   (uninstall script)"
Write-Host "    |   +-- uninstall.window.cmd   (uninstall by double-click)"
Write-Host "    +-- jdk/            (Java for SolonCode, if copied or downloaded)"
Write-Host "    +-- skills/         (skill modules)"
Write-Host "    +-- commands/       (custom commands)"
Write-Host ""
Write-Host "  [Tip] To use soloncode immediately in current terminal:" -ForegroundColor Yellow
Write-Host "    PowerShell: `$env:Path += ';' + '$($TARGET_BIN_DIR.Replace("'", "''"))'"
Write-Host ""
# If not called from setup.ps1, wait for user input
if (-not $env:SOLONCODE_SETUP) {
    Read-Host "Press Enter to exit"
}
