# Флешка мастера: «облегчённая» Windows 10/11 из ОФИЦИАЛЬНОГО образа.
# Убирает предустановленные приложения-рекламу, советы, рекламный ID, ленту новостей,
# предложения в Пуске. НЕ трогает: Защитник, обновления Windows, Microsoft Store,
# калькулятор, фото, блокнот, Xbox. Всё убранное можно вернуть (пункт «Вернуть»
# или из Microsoft Store). Журналов на ПК не оставляет
param([switch]$Auto, [switch]$Undo, [switch]$Fresh)

$ErrorActionPreference = 'Continue'
$me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    $a = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    if ($Auto) { $a += ' -Auto' }; if ($Undo) { $a += ' -Undo' }; if ($Fresh) { $a += ' -Fresh' }
    if ([Environment]::OSVersion.Version.Major -ge 10 -and (Test-Path "$env:SystemRoot\System32\conhost.exe")) {
        try { Start-Process "$env:SystemRoot\System32\conhost.exe" -Verb RunAs -ArgumentList ("powershell.exe " + $a) -ErrorAction Stop }
        catch { Start-Process powershell.exe -Verb RunAs -ArgumentList $a }
    } else { Start-Process powershell.exe -Verb RunAs -ArgumentList $a }
    exit
}

# ---- Внешний вид: крупный шрифт, тёмный фон, широкое окно ----
function Set-Font {
    # Шрифт с русскими буквами. На старых ПК консоль бывает в точечном шрифте «Terminal» — в нём русский текст пропадает.
    $size = 20
    try { $vres = [int]((Get-CimInstance Win32_VideoController | Measure-Object CurrentVerticalResolution -Maximum).Maximum); if ($vres -ge 1000) { $size = 24 } elseif ($vres -gt 0 -and $vres -lt 800) { $size = 16 } } catch {}
    try {
        if (-not ('MKFont.Con' -as [type])) {
            Add-Type -Namespace MKFont -Name Con -MemberDefinition @"
[StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
public struct FONTX { public int cbSize; public int nFont; public short X; public short Y; public int Family; public int Weight; [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string Face; }
[DllImport("kernel32.dll", SetLastError = true)] public static extern IntPtr GetStdHandle(int h);
[DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] public static extern bool SetCurrentConsoleFontEx(IntPtr h, bool max, ref FONTX f);
[DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] public static extern bool GetCurrentConsoleFontEx(IntPtr h, bool max, ref FONTX f);
"@
        }
        $h = [MKFont.Con]::GetStdHandle(-11)
        foreach ($face in @('Consolas', 'Lucida Console')) {
            $f = New-Object MKFont.Con+FONTX
            $f.cbSize = [Runtime.InteropServices.Marshal]::SizeOf($f); $f.X = 0; $f.Y = $size; $f.Family = 54; $f.Weight = 400; $f.Face = $face
            [MKFont.Con]::SetCurrentConsoleFontEx($h, $false, [ref]$f) | Out-Null
            $g = New-Object MKFont.Con+FONTX; $g.cbSize = $f.cbSize
            if ([MKFont.Con]::GetCurrentConsoleFontEx($h, $false, [ref]$g) -and $g.Face -eq $face) { return $true }
        }
    } catch {}
    # Шрифт не сменился — включаю русскую кодовую страницу 866, её точечный шрифт тоже показывает кириллицу
    try { [Console]::OutputEncoding = [Text.Encoding]::GetEncoding(866) } catch {}
    return $false
}
function Set-Look {
    Set-Font | Out-Null
    try {
        $raw = $Host.UI.RawUI
        $raw.BackgroundColor = 'Black'; $raw.ForegroundColor = 'Gray'
        $max = $raw.MaxPhysicalWindowSize
        $w = [math]::Min(110, $max.Width); $h = [math]::Min(38, $max.Height)
        $b = $raw.BufferSize; if ($b.Width -lt $w) { $b.Width = $w }; $b.Height = 3000; $raw.BufferSize = $b
        $ws = $raw.WindowSize; $ws.Width = $w; $ws.Height = $h; $raw.WindowSize = $ws
        $b = $raw.BufferSize; $b.Width = $w; $raw.BufferSize = $b
    } catch {}
    Clear-Host
}
function Banner([string]$sub = '') {
    Clear-Host
    $w = 64; try { $w = [math]::Max(40, [math]::Min(80, $Host.UI.RawUI.WindowSize.Width - 6)) } catch {}
    $line = [string][char]0x2550 * $w
    function Mid([string]$t) { $p = [math]::Max(0, [int][math]::Floor(($w - $t.Length) / 2)); return (' ' * $p) + $t + (' ' * [math]::Max(0, $w - $p - $t.Length)) }
    $v = [char]0x2551
    Write-Host ''
    Write-Host ("  " + [char]0x2554 + $line + [char]0x2557) -ForegroundColor DarkCyan
    Write-Host ("  $v") -ForegroundColor DarkCyan -NoNewline; Write-Host (Mid 'ФЛЕШКА МАСТЕРА') -ForegroundColor White -NoNewline; Write-Host "$v" -ForegroundColor DarkCyan
    if ($sub) { Write-Host ("  $v") -ForegroundColor DarkCyan -NoNewline; Write-Host (Mid $sub) -ForegroundColor Cyan -NoNewline; Write-Host "$v" -ForegroundColor DarkCyan }
    Write-Host ("  " + [char]0x255A + $line + [char]0x255D) -ForegroundColor DarkCyan
    Write-Host ''
}
function Item([string]$k, [string]$t, [string]$c = 'White') {
    Write-Host '    ' -NoNewline; Write-Host " $k " -BackgroundColor DarkCyan -ForegroundColor White -NoNewline; Write-Host "  $t" -ForegroundColor $c
}
$Host.UI.RawUI.WindowTitle = 'Tunevo: облегчённая Windows'
if ($env:MK_GUI -eq '1') { . (Join-Path $PSScriptRoot 'Gui-Mode.ps1') }
if (-not $Auto) { Set-Look; Banner 'Убрать рекламу и лишние приложения' }

# Что убираем (всё это ставится обратно из Microsoft Store)
# На рабочем ПК клиента — только то, чем никто не пользуется (реклама, демо, игры-реклама).
$apps = @(
    'Microsoft.BingNews', 'Microsoft.BingWeather', 'Microsoft.BingSearch', 'Microsoft.GetHelp', 'Microsoft.Getstarted',
    'Microsoft.Microsoft3DViewer', 'Microsoft.MicrosoftOfficeHub', 'Microsoft.MicrosoftSolitaireCollection',
    'Microsoft.MixedReality.Portal', 'Microsoft.SkypeApp', 'Microsoft.Wallet', 'Microsoft.WindowsFeedbackHub',
    'Microsoft.Messaging', 'Microsoft.OneConnect', 'Microsoft.Print3D', 'Clipchamp.Clipchamp', 'MicrosoftTeams',
    'Microsoft.Windows.DevHome', 'MicrosoftCorporationII.MicrosoftFamily', '*CandyCrush*', '*king.com*'
)
# Только на свежей Windows (ставится с флешки, данных ещё нет): ещё и то, где у человека могут быть почта, чаты, музыка.
if ($Fresh) {
    $apps += 'Microsoft.People', 'Microsoft.WindowsMaps', 'Microsoft.ZuneMusic', 'Microsoft.ZuneVideo', 'Microsoft.YourPhone',
        'Microsoft.Todos', 'Microsoft.PowerAutomateDesktop', 'MSTeams', 'Microsoft.OutlookForWindows', 'Microsoft.Copilot',
        '*Spotify*', '*Disney*', '*TikTok*', '*Facebook*', '*Instagram*', '*Netflix*'
}
# Настройки: путь, имя, значение «облегчённо», значение «как было» ($null = удалить)
$regs = @(
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\CloudContent', 'DisableWindowsConsumerFeatures', 1, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\CloudContent', 'DisableSoftLanding', 1, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\DataCollection', 'AllowTelemetry', 1, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\DataCollection', 'DoNotShowFeedbackNotifications', 1, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\AdvertisingInfo', 'DisabledByGroupPolicy', 1, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\Windows Search', 'AllowCortana', 0, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\Windows Feeds', 'EnableFeeds', 0, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Dsh', 'AllowNewsAndInterests', 0, $null),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Windows\WindowsCopilot', 'TurnOffWindowsCopilot', 1, $null),
    @('HKCU:\Software\Policies\Microsoft\Windows\WindowsCopilot', 'TurnOffWindowsCopilot', 1, $null),
    @('HKCU:\Software\Policies\Microsoft\Windows\Explorer', 'DisableSearchBoxSuggestions', 1, $null),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\Search', 'BingSearchEnabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\AdvertisingInfo', 'Enabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Advanced', 'ShowSyncProviderNotifications', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SilentInstalledAppsEnabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SystemPaneSuggestionsEnabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SoftLandingEnabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'PreInstalledAppsEnabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'OemPreInstalledAppsEnabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SubscribedContent-338388Enabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SubscribedContent-338389Enabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SubscribedContent-353694Enabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SubscribedContent-353696Enabled', 0, 1),
    @('HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager', 'SubscribedContent-310093Enabled', 0, 1)
)

function Ask([string]$q) { if ($Auto) { return $true }; $a = Read-Host "$q (д/н)"; return ($a -match '^(д|Д|l|L|y|Y)') }

function Do-Light {
    if (-not $Auto) {
        Write-Host 'Что будет сделано:' -ForegroundColor Cyan
        Write-Host ' - удалены предустановленные приложения: новости, погода, советы, Skype, Solitaire, Clipchamp, игры-реклама и т.п.'
        Write-Host ' НЕ трогается на рабочем ПК: почта Outlook, Teams для работы, Spotify, Netflix, плеер, «Связь с телефоном».' -ForegroundColor Green
        Write-Host ' - выключены реклама в Пуске, «советы», рекламный ID, лента новостей, Copilot, Bing в поиске'
        Write-Host ' - служба сбора диагностики (DiagTrack) выключена'
        Write-Host ' НЕ трогается: Защитник, обновления, Microsoft Store, калькулятор, фото, блокнот, Xbox.' -ForegroundColor Green
        if (-not (Ask 'Делаем?')) { return }
        try { Enable-ComputerRestore -Drive "$env:SystemDrive\" -ErrorAction Stop; Checkpoint-Computer -Description 'Tunevo: перед облегчением' -RestorePointType MODIFY_SETTINGS -ErrorAction Stop; Write-Host 'Точка восстановления создана.' -ForegroundColor Green }
        catch { Write-Host 'Точку восстановления создать не вышло (бывает раз в сутки). Всё убранное можно вернуть пунктом «Вернуть».' -ForegroundColor Yellow }
    }
    Write-Host 'Убираю лишние приложения...' -ForegroundColor Cyan
    foreach ($n in $apps) {
        Get-AppxProvisionedPackage -Online -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -like $n } |
            ForEach-Object { Write-Host "  - $($_.DisplayName)"; Remove-AppxProvisionedPackage -Online -PackageName $_.PackageName -ErrorAction SilentlyContinue | Out-Null }
        Get-AppxPackage -AllUsers -Name $n -ErrorAction SilentlyContinue |
            ForEach-Object { Write-Host "  - $($_.Name)"; Remove-AppxPackage -Package $_.PackageFullName -AllUsers -ErrorAction SilentlyContinue }
    }
    Write-Host 'Выключаю рекламу и советы...' -ForegroundColor Cyan
    foreach ($r in $regs) {
        if (-not (Test-Path $r[0])) { New-Item -Path $r[0] -Force | Out-Null }
        Set-ItemProperty -Path $r[0] -Name $r[1] -Value $r[2] -Type DWord -Force
    }
    Set-Service -Name DiagTrack -StartupType Disabled -ErrorAction SilentlyContinue
    Stop-Service -Name DiagTrack -Force -ErrorAction SilentlyContinue
    Write-Host 'Готово. Облегчение сделано. Вернуть можно этим же файлом (пункт 2).' -ForegroundColor Green
}

function Do-Undo {
    if (-not (Ask 'Вернуть настройки как в обычной Windows?')) { return }
    foreach ($r in $regs) {
        if ($null -eq $r[3]) { Remove-ItemProperty -Path $r[0] -Name $r[1] -ErrorAction SilentlyContinue }
        else { if (-not (Test-Path $r[0])) { New-Item -Path $r[0] -Force | Out-Null }; Set-ItemProperty -Path $r[0] -Name $r[1] -Value $r[3] -Type DWord -Force }
    }
    Set-Service -Name DiagTrack -StartupType Automatic -ErrorAction SilentlyContinue
    Start-Service -Name DiagTrack -ErrorAction SilentlyContinue
    Write-Host 'Настройки возвращены. Нужные приложения (Погода, Skype, Teams и т.д.) поставь из Microsoft Store.' -ForegroundColor Green
    Start-Process 'ms-windows-store:'
}

if ($Undo) { Do-Undo }
elseif ($Auto) { Do-Light }
else {
    Write-Host 'ОБЛЕГЧЁННАЯ WINDOWS (из официальной Windows, без пиратских сборок)' -ForegroundColor White
    Item '1' 'Облегчить эту Windows'
    Item '2' 'Отменить изменения'
    switch (Read-Host 'Выбор') { '1' { Do-Light } '2' { Do-Undo } }
    Read-Host 'Нажми Enter, чтобы закрыть' | Out-Null
}
