#requires -Version 2.0
# =============================================
#  SolonCode Web 快捷方式（Windows）
#
#  用法：shortcut.ps1 create | remove
#    create  桌面与开始菜单各一个 "SolonCode Web"（当前用户，不需要管理员权限）
#    remove  删除上面创建的快捷方式（只删指向本安装 soloncode-web.ps1 的）
#
#  快捷方式以隐藏窗口运行同目录的 soloncode-web.ps1：已在运行就打开浏览器，否则后台启动 Web 服务。
#  调用方：install.ps1（create，SOLONCODE_SHORTCUT=skip 时不调用）、uninstall.ps1（remove）。
#  一律用 "powershell -NoProfile -ExecutionPolicy Bypass -File shortcut.ps1 <命令>" 另起进程调用，只看返回码。
# =============================================
param([string]$Command)
$ErrorActionPreference = "Stop"

$Name = "SolonCode Web"
$BinDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$Launcher = Join-Path $BinDir "soloncode-web.ps1"
$AppHost = Join-Path $BinDir "SolonCodeWebHost.exe"
$IconFile = Join-Path (Join-Path $BinDir "icons") "soloncode.ico"

function Get-ShortcutPaths {
    $paths = @()
    # .NET 2.0 / PowerShell 2.0 对 SpecialFolder 的名称解析不统一，使用枚举值更稳：
    # DesktopDirectory=16，Programs=2（当前用户，不是 Common Programs）。
    foreach ($folder in @(16, 2)) {
        try {
            $dir = [Environment]::GetFolderPath([Environment+SpecialFolder]$folder)
            if ($dir) { $paths += (Join-Path $dir "$Name.lnk") }
        } catch { }
    }
    return $paths
}

# 是不是本脚本创建的（remove / 覆盖前核对）。同时认领旧版 PowerShell 快捷方式，
# 这样升级时会原位更新用户桌面/开始菜单上的旧目标，而不是留下只会启动后台服务的旧入口。
function Test-OurShortcut($Shell, [string]$Path) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $false }
    try {
        $link = $Shell.CreateShortcut($Path)
        if ([string]::Equals([string]$link.TargetPath, $AppHost, [System.StringComparison]::OrdinalIgnoreCase)) { return $true }
        $arguments = [string]$link.Arguments
        return ($arguments.IndexOf("soloncode-web.ps1", [System.StringComparison]::OrdinalIgnoreCase) -ge 0 -and
                $arguments.IndexOf("-File", [System.StringComparison]::OrdinalIgnoreCase) -ge 0)
    } catch { return $false }
}

function New-WebShortcuts {
    if (-not (Test-Path -LiteralPath $AppHost -PathType Leaf)) {
        Write-Host "      [Warn] $AppHost not found; native application shortcuts were not created" -ForegroundColor Yellow
        return $false
    }
    $shell = New-Object -ComObject WScript.Shell
    $ok = $true
    foreach ($path in Get-ShortcutPaths) {
        try {
            if ((Test-Path -LiteralPath $path) -and -not (Test-OurShortcut $shell $path)) {
                Write-Host "      [Warn] $path exists and was not created by SolonCode; left unchanged" -ForegroundColor Yellow
                continue
            }
            [void][System.IO.Directory]::CreateDirectory((Split-Path -Parent $path))
            $link = $shell.CreateShortcut($path)
            # 直接启动原生 GUI 宿主，不再经过 PowerShell 快捷方式包装。
            $link.TargetPath = $AppHost
            $link.Arguments = ""
            $link.WorkingDirectory = $BinDir
            $link.WindowStyle = 1
            $link.Description = "SolonCode Web desktop application"
            if (Test-Path -LiteralPath $IconFile -PathType Leaf) { $link.IconLocation = "$IconFile,0" }
            $link.Save()
            Write-Host "      Created: $path" -ForegroundColor Gray
        } catch {
            Write-Host "      [Warn] Could not create $($path): $($_.Exception.Message)" -ForegroundColor Yellow
            $ok = $false
        }
    }
    return $ok
}

function Remove-WebShortcuts {
    $shell = New-Object -ComObject WScript.Shell
    foreach ($path in Get-ShortcutPaths) {
        if (Test-OurShortcut $shell $path) {
            try {
                Remove-Item -LiteralPath $path -Force
                Write-Host "      Removed: $path" -ForegroundColor Gray
            } catch {
                Write-Host "      [Warn] Could not remove $($path): $($_.Exception.Message)" -ForegroundColor Yellow
            }
        }
    }
    return $true
}

try {
    if ($Command -eq "create") {
        if (@(New-WebShortcuts)[-1] -eq $true) { exit 0 }
        exit 1
    }
    if ($Command -eq "remove") {
        $null = Remove-WebShortcuts
        exit 0
    }
    Write-Host "Usage: shortcut.ps1 create | remove"
    exit 2
} catch {
    Write-Host "      [Warn] $($_.Exception.Message)" -ForegroundColor Yellow
    exit 1
}
