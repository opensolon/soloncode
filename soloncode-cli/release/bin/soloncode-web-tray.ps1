#requires -Version 2.0
# SolonCode Web Windows notification-area host. Uses WinForms for Unicode, modern menus.
param()
$ErrorActionPreference = "Stop"
$BinDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$Launcher = Join-Path $BinDir "soloncode-web.ps1"
$IconFile = Join-Path (Join-Path $BinDir "icons") "soloncode.ico"
$Port = 4808
$Url = "http://localhost:$Port/"
$Mutex = $null
$Icon = $null
$Timer = $null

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

    $menu = New-Object System.Windows.Forms.ContextMenuStrip
    $openItem = New-Object System.Windows.Forms.ToolStripMenuItem($openText)
    $quitItem = New-Object System.Windows.Forms.ToolStripMenuItem($quitText)
    [void]$menu.Items.Add($openItem)
    [void]$menu.Items.Add($quitItem)

    $Icon = New-Object System.Windows.Forms.NotifyIcon
    if (Test-Path -LiteralPath $IconFile -PathType Leaf) {
        $Icon.Icon = New-Object System.Drawing.Icon($IconFile)
    } else {
        $Icon.Icon = [System.Drawing.SystemIcons]::Application
    }
    $Icon.Text = "SolonCode Web"
    $Icon.ContextMenuStrip = $menu
    $Icon.Visible = $true
    $Icon.add_DoubleClick({ try { Start-Process $Url } catch { } })
    $openItem.add_Click({ try { Start-Process $Url } catch { } })
    $quitItem.add_Click({
        try {
            $hostExe = Join-Path $env:SystemRoot "System32\WindowsPowerShell\v1.0\powershell.exe"
            $args = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$Launcher`" stop-shortcut"
            Start-Process -FilePath $hostExe -ArgumentList $args -WindowStyle Hidden | Out-Null
        } catch { }
        $Icon.Visible = $false
        [System.Windows.Forms.Application]::Exit()
    })

    # Java 服务退出时自动清理常驻图标；不要留下误导用户的孤儿托盘项。
    $Timer = New-Object System.Windows.Forms.Timer
    $Timer.Interval = 2500
    $Timer.add_Tick({
        $response = $null
        try {
            $request = [System.Net.HttpWebRequest]::Create("http://127.0.0.1:$Port/web/instance/info")
            $request.Proxy = $null
            $request.Timeout = 1200
            $response = $request.GetResponse()
            $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
            $body = $reader.ReadToEnd()
            if ($body -notmatch '"product"\s*:\s*"soloncode"') { [System.Windows.Forms.Application]::Exit() }
        } catch { [System.Windows.Forms.Application]::Exit() }
        finally { if ($null -ne $response) { try { $response.Close() } catch { } } }
    })
    $Timer.Start()
    [System.Windows.Forms.Application]::Run()
} catch {
    # Tray affordance is optional; the Web service must continue if Windows UI is unavailable.
} finally {
    if ($null -ne $Timer) { $Timer.Stop(); $Timer.Dispose() }
    if ($null -ne $Icon) { $Icon.Visible = $false; $Icon.Dispose() }
    if ($null -ne $Mutex) { $Mutex.ReleaseMutex(); $Mutex.Dispose() }
}
