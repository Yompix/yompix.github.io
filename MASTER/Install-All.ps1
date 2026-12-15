# Флешка мастера: ставит драйверы и программы после установки Windows.
# Запускается сам при первом входе в Windows (из windows-auto.xml),
# или вручную: файл "2_Установить_всё.cmd" в папке MASTER.
# Ничего не пишет на флешку, кроме журналов SDIO в папке SDIO.

$ErrorActionPreference = 'Continue'
$root = $PSScriptRoot

# --- нужны права администратора ---
$me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Start-Process powershell.exe -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    exit
}

# --- настройки ---
$EnableNetFx3 = $true      # включить .NET Framework 3.5 (для старых программ), только при интернете

$Host.UI.RawUI.WindowTitle = 'Флешка мастера: драйверы и программы'
# Журнал и отчёт — на флешку (папка MASTER\_Отчёты), на ПК клиента ничего не оставляем
$logDir = Join-Path $PSScriptRoot '_Отчёты'
$logOk = $false
try { New-Item -ItemType Directory -Force -Path $logDir -ErrorAction Stop | Out-Null; $logOk = $true } catch {}
$stamp = Get-Date -Format 'yyyy-MM-dd_HH-mm'
if ($logOk) { try { Start-Transcript -Path (Join-Path $logDir "Установка_${stamp}_журнал.txt") | Out-Null } catch {} }
$report = New-Object System.Collections.Generic.List[string]

function Say([string]$t, [string]$c = 'Cyan') { Write-Host ''; Write-Host "== $t" -ForegroundColor $c }
function Add-Report([string]$t) { $report.Add($t); Write-Host "   $t" }

if ($env:MK_GUI -eq '1') { . (Join-Path $PSScriptRoot 'Gui-Mode.ps1'); function Say([string]$t, [string]$c = 'Cyan') { MkSend 'SAY' @($t) } }
function Test-Internet {
    try {
        $r = Invoke-WebRequest -Uri 'http://www.msftconnecttest.com/connecttest.txt' -UseBasicParsing -TimeoutSec 8
        return ($r.Content -like 'Microsoft Connect Test*')
    } catch { return $false }
}

function Run-Wait([string]$file, [string]$arguments, [int]$timeoutSec = 900, [string]$workDir = $null) {
    $p = @{ FilePath = $file; PassThru = $true }
    if ($arguments) { $p.ArgumentList = $arguments }
    if ($workDir)   { $p.WorkingDirectory = $workDir }
    try { $proc = Start-Process @p } catch { return 'не запустился' }
    if (-not $proc.WaitForExit($timeoutSec * 1000)) { return 'долго, пропущено' }
    return $proc.ExitCode
}

# Тихие ключи для известных программ (если в скачанном описании их нет)
$Known = @{
    '7zip.7zip'                         = '/S'
    'VideoLAN.VLC'                      = '/S'
    'Notepad++.Notepad++'               = '/S'
    'Mozilla.Firefox'                   = '/S'
    'Google.Chrome'                     = '/silent /install'
    'Microsoft.DirectX'                 = '/Q'
    'Microsoft.VCRedist.2015+.x64'      = '/install /quiet /norestart'
    'Microsoft.VCRedist.2015+.x86'      = '/install /quiet /norestart'
    'Microsoft.VCRedist.2013.x64'       = '/install /quiet /norestart'
    'Microsoft.VCRedist.2013.x86'       = '/install /quiet /norestart'
    'Microsoft.VCRedist.2012.x64'       = '/install /quiet /norestart'
    'Microsoft.VCRedist.2012.x86'       = '/install /quiet /norestart'
    'Microsoft.VCRedist.2010.x64'       = '/q /norestart'
    'Microsoft.VCRedist.2010.x86'       = '/q /norestart'
    'Microsoft.VCRedist.2008.x64'       = '/q'
    'Microsoft.VCRedist.2008.x86'       = '/q'
    'Microsoft.DotNet.DesktopRuntime.8' = '/install /quiet /norestart'
    'Microsoft.DotNet.DesktopRuntime.10'= '/install /quiet /norestart'
}
$ByType = @{
    'nullsoft' = '/S'
    'inno'     = '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART /SP-'
    'burn'     = '/install /quiet /norestart'
}

function Install-Local([string]$id, [string]$dir) {
    $f = Get-ChildItem -Path $dir -File -ErrorAction SilentlyContinue |
         Where-Object { $_.Extension -in '.exe', '.msi', '.msix', '.msixbundle', '.appx', '.appxbundle' } |
         Sort-Object Length -Descending | Select-Object -First 1
    if (-not $f) { return $false }

    $type = ''; $silent = ''
    $yaml = Get-ChildItem -Path $dir -Filter *.yaml -File -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($yaml) {
        $t = Get-Content -Path $yaml.FullName -Raw
        if ($t -match '(?m)^\s*InstallerType:\s*(\S+)') { $type = $Matches[1].Trim("'`"").ToLower() }
        if ($t -match '(?m)^\s*Silent:\s*(.+)$')        { $silent = $Matches[1].Trim().Trim("'`"") }
    }

    switch ($f.Extension.ToLower()) {
        '.msi' {
            $rc = Run-Wait 'msiexec.exe' "/i `"$($f.FullName)`" /qn /norestart ALLUSERS=1"
        }
        { $_ -in '.msix', '.msixbundle', '.appx', '.appxbundle' } {
            try { Add-AppxPackage -Path $f.FullName -ErrorAction Stop; $rc = 0 } catch { $rc = 'ошибка msix' }
        }
        default {
            $sw = $silent
            if (-not $sw -and $Known.ContainsKey($id)) { $sw = $Known[$id] }
            if (-not $sw -and $ByType.ContainsKey($type)) { $sw = $ByType[$type] }
            if (-not $sw) { $sw = '/S' }
            $rc = Run-Wait $f.FullName $sw
        }
    }
    if ($rc -in 0, 3010, 1641) { Add-Report "OK (с флешки): $id"; return $true }
    Add-Report "Не вышло с флешки: $id (код $rc), попробую через интернет"
    return $false
}

function Ensure-Winget {
    if (Get-Command winget -ErrorAction SilentlyContinue) { return $true }
    try { Add-AppxPackage -RegisterByFamilyName -MainPackage Microsoft.DesktopAppInstaller_8wekyb3d8bbwe -ErrorAction Stop } catch {}
    Start-Sleep -Seconds 5
    $env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User') + ";$env:LOCALAPPDATA\Microsoft\WindowsApps"
    return [bool](Get-Command winget -ErrorAction SilentlyContinue)
}

function Install-Online([string]$id) {
    $common = @('install', '--id', $id, '--exact', '--source', 'winget', '--silent',
                '--accept-package-agreements', '--accept-source-agreements', '--disable-interactivity')
    & winget @common --scope machine
    $rc = $LASTEXITCODE
    if ($rc -ne 0) { & winget @common; $rc = $LASTEXITCODE }
    # -1978335189 = уже установлено / обновление не нужно
    if ($rc -eq 0 -or $rc -eq -1978335189) { Add-Report "OK (интернет): $id"; return }
    Add-Report "ОШИБКА: $id (код winget $rc)"
}

Write-Host 'Флешка мастера. Не вынимай флешку, пока это окно не скажет "Готово".' -ForegroundColor Yellow
Write-Host "Флешка: $root"

# ---------- Шаг 1: драйверы ----------
Say 'Шаг 1 из 3: драйверы (Snappy Driver Installer Origin)'
$sdioDir = Join-Path $root 'SDIO'
if ([Environment]::Is64BitOperatingSystem) { $pattern = 'SDIO_x64*.exe' } else { $pattern = 'SDIO_R*.exe' }
$sdio = Get-ChildItem -Path $sdioDir -Filter $pattern -File -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
if ($sdio) {
    Write-Host '   Ставлю драйверы, это может занять 5-20 минут...'
    $rc = Run-Wait $sdio.FullName '-license -expertmode -nostop -autoinstall -autoclose' 3600 $sdioDir
    Add-Report "Драйверы: SDIO закончил (код $rc)"
} else {
    Add-Report 'Драйверы: в папке MASTER\SDIO нет SDIO, шаг пропущен'
}

# ---------- Шаг 2: программы ----------
Say 'Шаг 2 из 3: программы'
$online = Test-Internet
if ($online) { Write-Host '   Интернет есть.' } else { Write-Host '   Интернета нет, ставлю только то, что лежит на флешке.' }
$winget = $false
if ($online) { $winget = Ensure-Winget; if (-not $winget) { Add-Report 'winget не найден, через интернет ставить нечем' } }

$list = Get-Content -Path (Join-Path $root 'programs.txt') -Encoding UTF8 -ErrorAction SilentlyContinue |
        ForEach-Object { ($_ -split '#')[0].Trim() } | Where-Object { $_ }
foreach ($id in $list) {
    Write-Host "-- $id"
    $dir = Join-Path (Join-Path $root 'Soft') $id
    $ok = $false
    if (Test-Path $dir) { $ok = Install-Local $id $dir }
    if (-not $ok) {
        if ($online -and $winget) { Install-Online $id }
        else { Add-Report "ПРОПУЩЕНО: $id (нет на флешке и нет интернета)" }
    }
}

# ---------- Шаг 3: компоненты Windows ----------
Say 'Шаг 3 из 3: компоненты Windows'
if ($EnableNetFx3 -and $online) {
    try {
        Enable-WindowsOptionalFeature -Online -FeatureName NetFx3 -All -NoRestart -ErrorAction Stop | Out-Null
        Add-Report 'OK: .NET Framework 3.5'
    } catch { Add-Report "Не удалось включить .NET 3.5: $($_.Exception.Message)" }
} else {
    Add-Report '.NET Framework 3.5 пропущен (нет интернета)'
}

# ---------- Отчёт ----------
try { Stop-Transcript | Out-Null } catch {}
$head = "Флешка мастера, отчёт от $(Get-Date -Format 'dd.MM.yyyy HH:mm')"
if ($logOk) {
    $repFile = Join-Path $logDir "Установка_${stamp}.txt"
    try { @($head, '') + $report | Set-Content -Path $repFile -Encoding UTF8 -ErrorAction Stop; Write-Host "Отчёт на флешке: $repFile" } catch {}
}
Say 'Готово. Флешку можно вынимать.' 'Green'
$a = Read-Host 'Перезагрузить компьютер сейчас, чтобы драйверы заработали? (д/н)'
if ($a -match '^(д|l|y|Д|L|Y)') { Restart-Computer -Force }
