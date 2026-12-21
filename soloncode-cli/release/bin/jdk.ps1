#requires -Version 2.0
# =============================================
#  Solon Code Java runtime helper (Windows PowerShell 2.0-5.1, PowerShell 7)
#
#  用法：jdk.ps1 check | ensure
#    check   只报告现状，不改动任何东西：能用哪个 Java；没有时能否自动下载。有可用 Java 返回 0，否则返回 1。
#    ensure  按顺序准备 Java，成功返回 0，失败返回 1：
#              1. 本脚本上一级的 jdk 目录（在安装包里就是包根的 jdk，用户自己放的，只读）：可用则复制到 .soloncode\jdk
#              2. 已有的 .soloncode\jdk 或 PATH 上的 java（版本 8..25）
#              3. 询问后下载 OpenJDK 官方构建（jdk.java.net）到 .soloncode\jdk，带进度条与 sha256 校验
#
#  Java 统一放在 %USERPROFILE%\.soloncode\jdk，只给 SolonCode 启动器用，不改系统的 JAVA_HOME / PATH。
#  调用方：install.ps1（预检 check、[6/6] ensure）；run.window.cmd 与安装后的 soloncode.ps1（找不到 Java 时 ensure）。
#  一律用 "powershell -NoProfile -ExecutionPolicy Bypass -File jdk.ps1 <命令>" 另起进程调用，结果只看返回码。
#  环境变量：SOLONCODE_JDK=ask（默认）| auto | skip；SOLONCODE_JDK_URL=自定义安装包地址（zip）
# =============================================
param([string]$Command)
$ErrorActionPreference = "Stop"
$SCRIPT_DIR = Split-Path -Parent $MyInvocation.MyCommand.Definition
$PACKAGE_JDK_DIR = Join-Path (Split-Path -Parent $SCRIPT_DIR) "jdk"
$JAVA_MIN = 8
$JAVA_MAX = 25
# OpenJDK 官方构建在 Windows 上只有 x64；8..25 范围内最新的是 25.0.2
$OPENJDK_VERSION = "25.0.2"
$OPENJDK_URL = "https://download.java.net/java/GA/jdk25.0.2/b1e0dfa218384cb9959bdcb897162d4e/10/GPL/openjdk-25.0.2_windows-x64_bin.zip"
$OPENJDK_SIZE = [long]221671696
# 下载包 + 解压后的 JDK 所需空间，约 600 MB
$JDK_REQUIRED_BYTES = [long]629145600
$TARGET_DIR = Join-Path $env:USERPROFILE ".soloncode"
$JDK_HOME_DIR = Join-Path $TARGET_DIR "jdk"

# 返回 java 的主版本号（1.8.0_x -> 8，17.0.1 -> 17），跑不起来或解析不了返回 $null。
# 不能用 "& java -version 2>&1"：stderr 会变成错误记录，在 ErrorActionPreference=Stop 下直接终止。
function Get-JavaMajor([string]$JavaExe) {
    try {
        $info = New-Object System.Diagnostics.ProcessStartInfo
        $info.FileName = $JavaExe
        $info.Arguments = "-version"
        $info.UseShellExecute = $false
        $info.CreateNoWindow = $true
        $info.RedirectStandardOutput = $true
        $info.RedirectStandardError = $true
        $probe = New-Object System.Diagnostics.Process
        $probe.StartInfo = $info
        if (-not $probe.Start()) { return $null }
        # -version 只写少量 stderr，按顺序读两个流不会死锁
        $text = $probe.StandardError.ReadToEnd()
        $null = $probe.StandardOutput.ReadToEnd()
        $probe.WaitForExit()
        $exitCode = $probe.ExitCode
        $probe.Dispose()
        if ($exitCode -ne 0) { return $null }
        # 跳过 "Picked up JAVA_TOOL_OPTIONS" 之类的提示行，只认 version "..."
        $match = [regex]::Match($text, 'version "([^"]+)"')
        if (-not $match.Success) { return $null }
        $version = $match.Groups[1].Value
        if ($version.StartsWith("1.")) { $version = $version.Substring(2) }
        $digits = [regex]::Match($version, '^\d+')
        if (-not $digits.Success) { return $null }
        return [int]$digits.Value
    } catch { return $null }
}

# 依次检查 %USERPROFILE%\.soloncode\jdk 与 PATH 上的 java（与启动器的选择顺序一致），
# 返回第一个版本在 JAVA_MIN..JAVA_MAX 内的 @{ Path; Major }，没有则返回 $null
function Find-UsableJava([switch]$Quiet) {
    $candidates = @()
    $privateJava = Join-Path (Join-Path $JDK_HOME_DIR "bin") "java.exe"
    if (Test-Path -LiteralPath $privateJava -PathType Leaf) { $candidates += $privateJava }
    $pathJava = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($pathJava) { $candidates += $pathJava.Definition }
    foreach ($candidate in $candidates) {
        $major = Get-JavaMajor $candidate
        if ($null -eq $major) {
            if (-not $Quiet) { Write-Host "      Ignored (cannot run): $candidate" -ForegroundColor Gray }
            continue
        }
        if ($major -ge $JAVA_MIN -and $major -le $JAVA_MAX) { return @{ Path = $candidate; Major = $major } }
        if (-not $Quiet) { Write-Host "      Ignored Java $major (supported: $JAVA_MIN - $JAVA_MAX): $candidate" -ForegroundColor Gray }
    }
    return $null
}

# ---------------------------------------------------------------------------
# 下载进度（与 setup/setup.ps1 保持一致）
# ---------------------------------------------------------------------------
function Format-JdkSize([double]$Bytes) {
    if ($Bytes -lt 0) { return "?" }
    if ($Bytes -ge 1GB) { return ("{0:0.00} GB" -f ($Bytes / 1GB)) }
    if ($Bytes -ge 1MB) { return ("{0:0.00} MB" -f ($Bytes / 1MB)) }
    if ($Bytes -ge 1KB) { return ("{0:0.0} KB" -f ($Bytes / 1KB)) }
    return ("{0} B" -f [int]$Bytes)
}

function Write-JdkProgressBar([long]$Current, [long]$Total) {
    $width = 30
    if ($Total -gt 0) {
        $pct = [int](($Current * 100) / $Total)
        if ($pct -gt 100) { $pct = 100 }
        $filled = [int](($pct * $width) / 100)
        $bar = '=' * $filled
        if ($filled -lt $width) { $bar += '>' + (' ' * ($width - $filled - 1)) }
        Write-Host ("`r  [{0}] {1,3}%  {2} / {3}   " -f $bar, $pct, (Format-JdkSize $Current), (Format-JdkSize $Total)) -NoNewline
    } else {
        Write-Host ("`r  Downloaded {0}   " -f (Format-JdkSize $Current)) -NoNewline
    }
}

function Enable-Tls12 {
    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor 3072
    } catch {
        throw "Cannot enable TLS 1.2 (update Windows/.NET, or install Java manually): $($_.Exception.Message)"
    }
}

function Invoke-JdkDownload([string]$Url, [string]$OutFile, [long]$KnownSize) {
    $response = $null
    $stream = $null
    $file = $null
    try {
        $downloadUri = [Uri]$Url
        # 只跟随 HTTPS 跳转，旧 .NET 可能允许降级到 HTTP
        for ($redirects = 0; ; $redirects++) {
            if ($downloadUri.Scheme -ne 'https') { throw "Refusing non-HTTPS download: $downloadUri" }
            $request = [Net.WebRequest]::Create($downloadUri)
            $request.Timeout = 60000
            $request.ReadWriteTimeout = 60000
            $request.UserAgent = "soloncode-installer"
            $request.AllowAutoRedirect = $false
            $response = $request.GetResponse()
            if (@(301, 302, 303, 307, 308) -notcontains [int]$response.StatusCode) { break }
            $location = $response.Headers['Location']
            if (-not $location -or $redirects -ge 10) { throw "Invalid or excessive HTTPS redirects." }
            $downloadUri = New-Object System.Uri -ArgumentList $downloadUri, $location
            $response.Close()
            $response = $null
        }
        $total = $response.ContentLength
        $display = $total
        if ($display -le 0) { $display = $KnownSize }
        $stream = $response.GetResponseStream()
        $file = [IO.File]::Create($OutFile)
        $buffer = New-Object byte[] 81920
        $downloaded = [long]0
        $lastDraw = 0
        Write-JdkProgressBar 0 $display
        while ($true) {
            $read = $stream.Read($buffer, 0, $buffer.Length)
            if ($read -le 0) { break }
            $file.Write($buffer, 0, $read)
            $downloaded += $read
            $now = [Environment]::TickCount
            if (($now - $lastDraw) -ge 100) {
                Write-JdkProgressBar $downloaded $display
                $lastDraw = $now
            }
        }
        if ($total -ge 0 -and $downloaded -ne $total) {
            throw "Incomplete download: expected $total bytes, received $downloaded."
        }
        $file.Close()
        $file = $null
        if ($display -le 0) { $display = $downloaded }
        Write-JdkProgressBar $downloaded $display
        Write-Host ""
    } catch {
        Write-Host ""
        throw
    } finally {
        foreach ($resource in @($file, $stream, $response)) {
            if ($null -ne $resource) { try { $resource.Close() } catch { } }
        }
    }
}

function Get-JdkFileSha256([string]$Path) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    $fileStream = [System.IO.File]::OpenRead($Path)
    try { return ([System.BitConverter]::ToString($sha.ComputeHash($fileStream))).Replace("-", "").ToLowerInvariant() }
    finally { $fileStream.Close() }
}

# 解压 zip：.NET 4.5 的 ZipFile -> Windows 10 自带的 tar.exe -> Shell.Application（PowerShell 2.0 也可用）
function Expand-JdkZip([string]$Zip, [string]$Destination) {
    $errors = @()
    try {
        Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction Stop
        [System.IO.Compression.ZipFile]::ExtractToDirectory($Zip, $Destination)
        return
    } catch { $errors += "ZipFile: $($_.Exception.Message)" }
    # 前一种方式可能解压了一半，换下一种前清空目标目录
    Get-ChildItem -LiteralPath $Destination -Force | ForEach-Object { Remove-Item -LiteralPath $_.FullName -Recurse -Force }
    $tarCommand = Get-Command tar -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($tarCommand) {
        # Windows 10 1803+ 自带的 tar.exe（bsdtar）能解 zip；PowerShell 7 的原生命令错误策略下失败会抛异常
        try {
            & $tarCommand.Definition -xf $Zip -C $Destination
            if ($LASTEXITCODE -eq 0) { return }
            $errors += "tar exit code $LASTEXITCODE"
        } catch { $errors += "tar: $($_.Exception.Message)" }
        Get-ChildItem -LiteralPath $Destination -Force | ForEach-Object { Remove-Item -LiteralPath $_.FullName -Recurse -Force }
    }
    try {
        $shell = New-Object -ComObject Shell.Application
        $source = $shell.NameSpace($Zip)
        $target = $shell.NameSpace($Destination)
        if ($null -eq $source -or $null -eq $target) { throw "Shell.Application cannot open the archive." }
        # 4 = 不显示进度窗口，16 = 遇到确认一律是
        $target.CopyHere($source.Items(), 20)
        # CopyHere 是异步的，会在解压完成前返回：等文件数连续 3 秒不变（最多 10 分钟）
        $lastCount = -1
        $stableSeconds = 0
        for ($waited = 0; $waited -lt 600 -and $stableSeconds -lt 3; $waited++) {
            Start-Sleep -Seconds 1
            $count = @(Get-ChildItem -LiteralPath $Destination -Recurse -Force -ErrorAction SilentlyContinue).Count
            if ($count -gt 0 -and $count -eq $lastCount) { $stableSeconds++ } else { $stableSeconds = 0 }
            $lastCount = $count
        }
        if ($stableSeconds -lt 3) { throw "Shell.Application extraction did not finish in time." }
        return
    } catch { $errors += "Shell.Application: $($_.Exception.Message)" }
    throw "Could not extract $Zip ($($errors -join '; '))"
}

# SOLONCODE_JDK=ask（默认）| auto | skip
function Confirm-JdkDownload([string]$Source) {
    if (Test-Path -LiteralPath $JDK_HOME_DIR) {
        Write-Host "      The existing $JDK_HOME_DIR cannot be used and will be replaced." -ForegroundColor Gray
    }
    $mode = $env:SOLONCODE_JDK
    if (-not $mode) { $mode = "ask" }
    if ($mode -eq "auto") { return $true }
    if ($mode -eq "skip") { return $false }
    # 非交互宿主（-NonInteractive、CI）里 Read-Host 会抛错，按默认的 Y 处理
    try { $answer = Read-Host "      Download $Source to $JDK_HOME_DIR? [Y/n]" } catch { $answer = "" }
    return -not ($answer -match '^\s*[Nn]')
}

# 下载、校验、解压 OpenJDK 到 %USERPROFILE%\.soloncode\jdk。先在同级临时目录里装好并试运行，
# 成功后才替换，失败不会留下半个 jdk 目录。
function Install-OpenJdk([string]$Url, [long]$KnownSize, [bool]$RequireChecksum) {
    Enable-Tls12
    # 官方包下载约 210 MB、解压后约 330 MB，下载前确认空间，免得下了几分钟才失败
    if ($KnownSize -gt 0) {
        $freeBytes = $null
        try { $freeBytes = (New-Object System.IO.DriveInfo ([System.IO.Path]::GetPathRoot($TARGET_DIR))).AvailableFreeSpace } catch { }
        if ($null -ne $freeBytes -and $freeBytes -lt $JDK_REQUIRED_BYTES) {
            throw "Not enough disk space for $TARGET_DIR`: about $(Format-JdkSize $JDK_REQUIRED_BYTES) is needed, $(Format-JdkSize $freeBytes) available"
        }
    }
    $tempDir = Join-Path $TARGET_DIR (".jdk-install-" + [Guid]::NewGuid().ToString("N"))
    [void][System.IO.Directory]::CreateDirectory($tempDir)
    try {
        $archive = Join-Path $tempDir "openjdk.zip"
        $extractDir = Join-Path $tempDir "extract"
        Write-Host "      Downloading $Url" -ForegroundColor Gray
        Invoke-JdkDownload -Url $Url -OutFile $archive -KnownSize $KnownSize

        # 校验和与安装包来自同一官方目录（<包地址>.sha256）
        $expected = $null
        $client = New-Object System.Net.WebClient
        try {
            $shaText = $client.DownloadString($Url + ".sha256")
            $shaMatch = [regex]::Match($shaText, '[0-9a-fA-F]{64}')
            if ($shaMatch.Success) { $expected = $shaMatch.Value.ToLowerInvariant() }
        } catch { } finally { $client.Dispose() }
        if ($expected) {
            $actual = Get-JdkFileSha256 $archive
            if ($actual -ne $expected) { throw "Checksum mismatch (expected $expected, got $actual)" }
            Write-Host "      Checksum verified (sha256)" -ForegroundColor Gray
        } elseif ($RequireChecksum) {
            throw "Could not fetch the checksum: $Url.sha256"
        } else {
            Write-Host "      [Warn] No checksum at $Url.sha256; skipping verification" -ForegroundColor Yellow
        }

        Write-Host "      Extracting..." -ForegroundColor Gray
        [void][System.IO.Directory]::CreateDirectory($extractDir)
        Expand-JdkZip $archive $extractDir
        Remove-Item -LiteralPath $archive -Force

        # 包里只有一个顶层目录 jdk-x.y.z\
        $homeDir = $null
        foreach ($dir in @(Get-ChildItem -LiteralPath $extractDir -Force | Where-Object { $_.PSIsContainer })) {
            if (Test-Path -LiteralPath (Join-Path (Join-Path $dir.FullName "bin") "java.exe") -PathType Leaf) {
                $homeDir = $dir.FullName
                break
            }
        }
        if (-not $homeDir) { throw "bin\java.exe not found in the downloaded package" }
        $major = Get-JavaMajor (Join-Path (Join-Path $homeDir "bin") "java.exe")
        if ($null -eq $major) { throw "The downloaded Java cannot run on this machine" }
        if ($major -lt $JAVA_MIN -or $major -gt $JAVA_MAX) { throw "The downloaded Java is version $major (supported: $JAVA_MIN - $JAVA_MAX)" }

        Set-JdkHome $homeDir $tempDir
        return $major
    } finally {
        try {
            if (Test-Path -LiteralPath $tempDir) { Remove-Item -LiteralPath $tempDir -Recurse -Force -ErrorAction Stop }
        } catch {
            Write-Host "      [Warn] Could not remove temporary directory '$tempDir': $($_.Exception.Message)" -ForegroundColor Yellow
        }
    }
}

# 用临时目录里已验证过的 JDK 替换 .soloncode\jdk；失败时放回旧目录，保持原状
function Set-JdkHome([string]$NewHome, [string]$TempDir) {
    $oldDir = Join-Path $TempDir "old"
    if (Test-Path -LiteralPath $JDK_HOME_DIR) {
        # SolonCode 正在用旧 jdk 运行时这里会因文件占用失败
        try { Move-Item -LiteralPath $JDK_HOME_DIR -Destination $oldDir -Force }
        catch { throw "Could not replace $JDK_HOME_DIR (close running SolonCode windows and retry): $($_.Exception.Message)" }
    }
    try { Move-Item -LiteralPath $NewHome -Destination $JDK_HOME_DIR -Force }
    catch {
        if (Test-Path -LiteralPath $oldDir) { Move-Item -LiteralPath $oldDir -Destination $JDK_HOME_DIR -Force }
        throw
    }
}

# 安装包旁边 jdk 目录的状态：State = none（没有）| ok（可用）| broken（跑不起来）| range（版本不在范围内）
function Get-PackageJdkState {
    # 从 .soloncode\bin 运行时，上一级的 jdk 就是 .soloncode\jdk 本身，不算“安装包旁边的 jdk”
    try {
        $packageFull = [System.IO.Path]::GetFullPath($PACKAGE_JDK_DIR).TrimEnd('\', '/')
        $homeFull = [System.IO.Path]::GetFullPath($JDK_HOME_DIR).TrimEnd('\', '/')
        if ([string]::Equals($packageFull, $homeFull, [System.StringComparison]::OrdinalIgnoreCase)) { return @{ State = "none"; Major = $null } }
    } catch { }
    $packageJava = Join-Path (Join-Path $PACKAGE_JDK_DIR "bin") "java.exe"
    if (-not (Test-Path -LiteralPath $packageJava -PathType Leaf)) { return @{ State = "none"; Major = $null } }
    $major = Get-JavaMajor $packageJava
    if ($null -eq $major) { return @{ State = "broken"; Major = $null } }
    if ($major -lt $JAVA_MIN -or $major -gt $JAVA_MAX) { return @{ State = "range"; Major = $major } }
    return @{ State = "ok"; Major = $major }
}

# .soloncode\jdk 是否已经就是安装包旁边的这份 JDK：同一路径，或 release 文件一致且能运行
# （免得每次重装都复制几百 MB）
function Test-PackageJdkInstalled {
    try {
        $packageFull = [System.IO.Path]::GetFullPath($PACKAGE_JDK_DIR).TrimEnd('\', '/')
        $homeFull = [System.IO.Path]::GetFullPath($JDK_HOME_DIR).TrimEnd('\', '/')
    } catch { return $false }
    if ([string]::Equals($packageFull, $homeFull, [System.StringComparison]::OrdinalIgnoreCase)) { return $true }
    $packageRelease = Join-Path $PACKAGE_JDK_DIR "release"
    $homeRelease = Join-Path $JDK_HOME_DIR "release"
    if (-not (Test-Path -LiteralPath $packageRelease -PathType Leaf)) { return $false }
    if (-not (Test-Path -LiteralPath $homeRelease -PathType Leaf)) { return $false }
    if (-not [string]::Equals([System.IO.File]::ReadAllText($packageRelease), [System.IO.File]::ReadAllText($homeRelease))) { return $false }
    return $null -ne (Get-JavaMajor (Join-Path (Join-Path $JDK_HOME_DIR "bin") "java.exe"))
}

# 把安装包旁边的 jdk 目录复制到 .soloncode\jdk：先复制到临时目录并试运行，成功后才替换
function Copy-PackageJdk {
    $tempDir = Join-Path $TARGET_DIR (".jdk-install-" + [Guid]::NewGuid().ToString("N"))
    $copyDir = Join-Path $tempDir "jdk"
    [void][System.IO.Directory]::CreateDirectory($copyDir)
    try {
        Write-Host "      Copying $PACKAGE_JDK_DIR -> $JDK_HOME_DIR ..." -ForegroundColor Gray
        Get-ChildItem -LiteralPath $PACKAGE_JDK_DIR -Force | ForEach-Object {
            Copy-Item -LiteralPath $_.FullName -Destination $copyDir -Recurse -Force
        }
        if ($null -eq (Get-JavaMajor (Join-Path (Join-Path $copyDir "bin") "java.exe"))) { throw "The copied Java cannot run" }
        Set-JdkHome $copyDir $tempDir
    } finally {
        try {
            if (Test-Path -LiteralPath $tempDir) { Remove-Item -LiteralPath $tempDir -Recurse -Force -ErrorAction Stop }
        } catch {
            Write-Host "      [Warn] Could not remove temporary directory '$tempDir': $($_.Exception.Message)" -ForegroundColor Yellow
        }
    }
}

# 官方构建只有 windows-x64；ARM64 走 x64 仿真（Windows 11）。返回不能自动下载的原因，可下载时返回 $null
function Get-OpenJdkPlatformError {
    if ($env:SOLONCODE_JDK_URL) { return $null }
    $cpuArch = $env:PROCESSOR_ARCHITEW6432
    if (-not $cpuArch) { $cpuArch = $env:PROCESSOR_ARCHITECTURE }
    if ($cpuArch -eq "AMD64" -or $cpuArch -eq "ARM64") { return $null }
    return "no official OpenJDK build for Windows $cpuArch"
}

function Write-ManualJavaHint {
    Write-Host "      Please install Java $JAVA_MIN - $JAVA_MAX manually, for example:" -ForegroundColor White
    Write-Host "        - OpenJDK builds: https://jdk.java.net/" -ForegroundColor White
    Write-Host "        - winget:         winget install Microsoft.OpenJDK.21" -ForegroundColor White
    Write-Host "      Or unpack a JDK into $JDK_HOME_DIR, then run 'soloncode'." -ForegroundColor White
}

# 只报告现状，不改动任何东西；有可用 Java 返回 $true
function Test-JavaStatus {
    $package = Get-PackageJdkState
    if ($package.State -eq "ok") {
        Write-Host "      Found Java $($package.Major) in $PACKAGE_JDK_DIR; it will be copied to $JDK_HOME_DIR" -ForegroundColor Gray
        return $true
    }
    $usableJava = Find-UsableJava -Quiet
    if ($usableJava) {
        Write-Host "      Found Java $($usableJava.Major): $($usableJava.Path)" -ForegroundColor Gray
        return $true
    }
    $platformError = Get-OpenJdkPlatformError
    if ($platformError) {
        Write-Host "      [Warn] No usable Java ($JAVA_MIN - $JAVA_MAX) found, and it cannot be downloaded automatically: $platformError" -ForegroundColor Yellow
    } else {
        Write-Host "      No usable Java ($JAVA_MIN - $JAVA_MAX) found; OpenJDK $OPENJDK_VERSION can be downloaded to $JDK_HOME_DIR" -ForegroundColor Gray
    }
    return $false
}

# 准备好 SolonCode 用的 Java；成功返回 $true
function Install-JavaRuntime {
    $package = Get-PackageJdkState
    if ($package.State -eq "ok") {
        if (Test-PackageJdkInstalled) {
            Write-Host "      Using Java $($package.Major): $JDK_HOME_DIR (same as $PACKAGE_JDK_DIR)" -ForegroundColor Gray
            return $true
        }
        try {
            Copy-PackageJdk
            Write-Host "      Copied Java $($package.Major) from $($PACKAGE_JDK_DIR): $JDK_HOME_DIR" -ForegroundColor Green
            return $true
        } catch {
            Write-Host "      [Error] $($_.Exception.Message)" -ForegroundColor Red
            Write-Host "      [Warn] Could not copy $PACKAGE_JDK_DIR; looking for another Java" -ForegroundColor Yellow
        }
    } elseif ($package.State -eq "broken") {
        Write-Host "      Ignored $PACKAGE_JDK_DIR (cannot run on this machine)" -ForegroundColor Gray
    } elseif ($package.State -eq "range") {
        Write-Host "      Ignored $($PACKAGE_JDK_DIR): Java $($package.Major) (supported: $JAVA_MIN - $JAVA_MAX)" -ForegroundColor Gray
    }

    $usableJava = Find-UsableJava
    if ($usableJava) {
        Write-Host "      Using Java $($usableJava.Major): $($usableJava.Path)" -ForegroundColor Gray
        return $true
    }
    $jdkUrl = $env:SOLONCODE_JDK_URL
    $customJdkUrl = [bool]$jdkUrl
    $platformError = Get-OpenJdkPlatformError
    if ($platformError) {
        Write-Host "      [Warn] No usable Java, and automatic download is unavailable: $platformError" -ForegroundColor Yellow
        Write-ManualJavaHint
        return $false
    }
    if (-not $customJdkUrl) {
        $jdkUrl = $OPENJDK_URL
        $cpuArch = $env:PROCESSOR_ARCHITEW6432
        if (-not $cpuArch) { $cpuArch = $env:PROCESSOR_ARCHITECTURE }
        if ($cpuArch -eq "ARM64") {
            # 官方没有 Windows ARM64 构建；Windows 11 ARM 可以仿真运行 x64 版，装完会试运行确认
            Write-Host "      Windows ARM64: using the x64 OpenJDK build (requires x64 emulation on Windows 11)" -ForegroundColor Gray
        }
    }
    if ($customJdkUrl) { $jdkSource = "Java from $jdkUrl" }
    else { $jdkSource = "OpenJDK $OPENJDK_VERSION (about $(Format-JdkSize $OPENJDK_SIZE))" }
    if (-not (Confirm-JdkDownload $jdkSource)) {
        Write-Host "      Skipped Java download." -ForegroundColor Gray
        Write-ManualJavaHint
        return $false
    }
    try {
        $knownSize = $OPENJDK_SIZE
        if ($customJdkUrl) { $knownSize = 0 }
        # 只取最后一个输出值（函数里的原生命令可能有零星输出）
        $installedMajor = @(Install-OpenJdk -Url $jdkUrl -KnownSize $knownSize -RequireChecksum (-not $customJdkUrl))[-1]
        Write-Host "      Installed Java $($installedMajor): $JDK_HOME_DIR" -ForegroundColor Green
        return $true
    } catch {
        Write-Host "      [Error] $($_.Exception.Message)" -ForegroundColor Red
        Write-Host "      [Warn] Java was not installed." -ForegroundColor Yellow
        Write-ManualJavaHint
        return $false
    }
}

# 函数里零星的管道输出可能混进返回值，只认最后一个值
try {
    if ($Command -eq "check") {
        if (@(Test-JavaStatus)[-1] -eq $true) { exit 0 }
        exit 1
    }
    if ($Command -eq "ensure") {
        if (@(Install-JavaRuntime)[-1] -eq $true) { exit 0 }
        exit 1
    }
    Write-Host "Usage: jdk.ps1 check | ensure"
    Write-Host "  check   report which Java SolonCode would use (exit 1 if none)"
    Write-Host "  ensure  copy, find or download Java 8 - 25 into $JDK_HOME_DIR (exit 1 on failure)"
    exit 2
} catch {
    Write-Host "      [Error] $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
