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

# 与 SolonCodeWebHost.exe 里 SetCurrentProcessExplicitAppUserModelID 的值保持一致。
$AppUserModelId = "Noear.SolonCode.Web"

# 窗口用了显式 AppUserModelID，快捷方式上必须写同一个 System.AppUserModel.ID：
# 否则任务栏把“固定的图标”和“运行中的窗口”当成两个应用，出现两个按钮。
# WScript.Shell 写不了这个属性，用 Shell 的 IPropertyStore（Win7 起就有，Server 2016 可用）。
function Set-ShortcutAppId([string]$Path, [string]$AppId) {
    if (-not ("SolonCodeShortcut.AppId" -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;
namespace SolonCodeShortcut {
    [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IPropertyStore {
        [PreserveSig] int GetCount(out uint count);
        [PreserveSig] int GetAt(uint index, out PropertyKey key);
        [PreserveSig] int GetValue(ref PropertyKey key, IntPtr value);
        [PreserveSig] int SetValue(ref PropertyKey key, ref PropVariant value);
        [PreserveSig] int Commit();
    }
    [StructLayout(LayoutKind.Sequential, Pack = 4)]
    struct PropertyKey { public Guid FormatId; public uint PropertyId; }
    [StructLayout(LayoutKind.Sequential)]
    struct PropVariant { public ushort VarType; public ushort R1; public ushort R2; public ushort R3; public IntPtr Value; public IntPtr Value2; }
    public static class AppId {
        [DllImport("ole32.dll")] static extern int PropVariantClear(ref PropVariant value);
        public static void Set(string path, string appId) {
            Type type = Type.GetTypeFromCLSID(new Guid("00021401-0000-0000-C000-000000000046"), true); // ShellLink
            object link = Activator.CreateInstance(type);
            try {
                IPersistFile file = (IPersistFile)link;
                file.Load(path, 2); // STGM_READWRITE
                IPropertyStore store = (IPropertyStore)link;
                PropertyKey key = new PropertyKey();
                key.FormatId = new Guid("9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3"); // PKEY_AppUserModel_ID
                key.PropertyId = 5;
                PropVariant value = new PropVariant();
                value.VarType = 31; // VT_LPWSTR
                value.Value = Marshal.StringToCoTaskMemUni(appId);
                try {
                    Marshal.ThrowExceptionForHR(store.SetValue(ref key, ref value));
                    Marshal.ThrowExceptionForHR(store.Commit());
                } finally { PropVariantClear(ref value); }
                file.Save(path, true);
            } finally { Marshal.FinalReleaseComObject(link); }
        }
    }
}
'@
    }
    [SolonCodeShortcut.AppId]::Set($Path, $AppId)
}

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
            try { Set-ShortcutAppId $path $AppUserModelId }
            catch { Write-Host "      [Warn] Could not set the taskbar identity of $($path): $($_.Exception.Message)" -ForegroundColor Yellow }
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
