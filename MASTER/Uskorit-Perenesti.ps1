# Флешка мастера: ускорение рабочей Windows и перенос на другой диск.
# Правила: сначала точка восстановления, перед каждым изменением вопрос,
# всё пишется в журнал C:\MasterKit\speedup-log.txt, оригиналы не удаляются,
# пока ты сам не проверишь и не скажешь удалить.

param([switch]$Check, [switch]$Zamer)
$KitVersion = '2026-12-14.20'
$ErrorActionPreference = 'Continue'
$me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    $arg = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""; if ($Check) { $arg += ' -Check' }; if ($Zamer) { $arg += ' -Zamer' }
    if ([Environment]::OSVersion.Version.Major -ge 10 -and (Test-Path "$env:SystemRoot\System32\conhost.exe")) {
        try { Start-Process "$env:SystemRoot\System32\conhost.exe" -Verb RunAs -ArgumentList ("powershell.exe " + $arg) -ErrorAction Stop }
        catch { Start-Process powershell.exe -Verb RunAs -ArgumentList $arg }
    } else { Start-Process powershell.exe -Verb RunAs -ArgumentList $arg }
    exit
}

# ---- Внешний вид: своя палитра, крупный шрифт, широкое окно ----
function Set-Palette {
    # Мягкая тёмная тема вместо кислотных стандартных цветов консоли. Если не вышло — останутся обычные цвета.
    try {
        if (-not ('MKLook.Pal' -as [type])) {
            Add-Type -Namespace MKLook -Name Pal -MemberDefinition @"
[StructLayout(LayoutKind.Sequential)] public struct COORD { public short X; public short Y; }
[StructLayout(LayoutKind.Sequential)] public struct RECT { public short L; public short T; public short R; public short B; }
[StructLayout(LayoutKind.Sequential)] public struct INFOEX {
  public int cbSize; public COORD Size; public COORD Cursor; public short Attr; public RECT Win; public COORD Max; public short Popup; public bool Fullscreen;
  [MarshalAs(UnmanagedType.ByValArray, SizeConst = 16)] public uint[] Colors; }
[DllImport("kernel32.dll", SetLastError = true)] public static extern IntPtr GetStdHandle(int h);
[DllImport("kernel32.dll", SetLastError = true)] public static extern bool GetConsoleScreenBufferInfoEx(IntPtr h, ref INFOEX i);
[DllImport("kernel32.dll", SetLastError = true)] public static extern bool SetConsoleScreenBufferInfoEx(IntPtr h, ref INFOEX i);
"@
        }
        $h = [MKLook.Pal]::GetStdHandle(-11)
        $i = New-Object MKLook.Pal+INFOEX
        $i.Colors = New-Object 'uint32[]' 16
        $i.cbSize = [Runtime.InteropServices.Marshal]::SizeOf($i)
        if (-not [MKLook.Pal]::GetConsoleScreenBufferInfoEx($h, [ref]$i)) { return }
        # RGB → COLORREF (0x00BBGGRR)
        $rgb = @('14151F','1F2335','2FA36B','1E8C9A','C0414F','8A4FD6','D69A2D','D5D8E0','5D6478','6EA8FE','63DC94','5CE1E6','FF6B7A','C792EA','FFD166','FFFFFF')
        for ($k = 0; $k -lt 16; $k++) { $c = $rgb[$k]; $i.Colors[$k] = [uint32]([Convert]::ToInt32($c.Substring(4, 2), 16) * 65536 + [Convert]::ToInt32($c.Substring(2, 2), 16) * 256 + [Convert]::ToInt32($c.Substring(0, 2), 16)) }
        $r = $i.Win; $r.R++; $r.B++; $i.Win = $r   # известная причуда Windows: иначе окно сжимается на 1
        [MKLook.Pal]::SetConsoleScreenBufferInfoEx($h, [ref]$i) | Out-Null
    } catch {}
}
function Set-Look {
    try {
        if (-not ('MKLook.Con' -as [type])) {
            Add-Type -Namespace MKLook -Name Con -MemberDefinition @"
[StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
public struct FONTX { public int cbSize; public int nFont; public short X; public short Y; public int Family; public int Weight; [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string Face; }
[DllImport("kernel32.dll", SetLastError = true)] public static extern IntPtr GetStdHandle(int h);
[DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] public static extern bool SetCurrentConsoleFontEx(IntPtr h, bool max, ref FONTX f);
"@
        }
        $vres = 0; try { $vres = [int]((Get-CimInstance Win32_VideoController | Measure-Object CurrentVerticalResolution -Maximum).Maximum) } catch {}
        $size = 20; if ($vres -ge 1000) { $size = 24 } elseif ($vres -gt 0 -and $vres -lt 800) { $size = 16 }
        $f = New-Object MKLook.Con+FONTX
        $f.cbSize = [Runtime.InteropServices.Marshal]::SizeOf($f); $f.X = 0; $f.Y = $size; $f.Family = 54; $f.Weight = 400; $f.Face = 'Consolas'
        [MKLook.Con]::SetCurrentConsoleFontEx([MKLook.Con]::GetStdHandle(-11), $false, [ref]$f) | Out-Null
    } catch {}
    Set-Palette
    try {
        $raw = $Host.UI.RawUI
        $raw.BackgroundColor = 'Black'; $raw.ForegroundColor = 'Gray'
        $max = $raw.MaxPhysicalWindowSize
        $w = [math]::Min(110, $max.Width); $h = [math]::Min(40, $max.Height)
        $b = $raw.BufferSize; if ($b.Width -lt $w) { $b.Width = $w }; $b.Height = 3000; $raw.BufferSize = $b
        $ws = $raw.WindowSize; $ws.Width = $w; $ws.Height = $h; $raw.WindowSize = $ws
        $b = $raw.BufferSize; $b.Width = $w; $raw.BufferSize = $b
    } catch {}
    Clear-Host
}
function UiWidth { $w = 72; try { $w = [math]::Max(44, [math]::Min(90, $Host.UI.RawUI.WindowSize.Width - 6)) } catch {}; return $w }
function PcLine {
    if ($script:pcLineCache) { return $script:pcLineCache }
    $t = ''
    try {
        $os = Get-CimInstance Win32_OperatingSystem
        $ram = [math]::Round($os.TotalVisibleMemorySize / 1MB, 1)
        $cf = (Get-PSDrive ($env:SystemDrive.Substring(0, 1)) -ErrorAction SilentlyContinue).Free
        $cap = ($os.Caption -replace 'Microsoft ', '' -replace 'Майкрософт ', '')
        $t = ('{0}  ·  {1}  ·  ОЗУ {2} ГБ  ·  C: свободно {3:N0} ГБ' -f $env:COMPUTERNAME, $cap, $ram, ($cf / 1GB))
    } catch { $t = $env:COMPUTERNAME }
    $script:pcLineCache = $t; return $t
}
function Banner([string]$sub = '') {
    Clear-Host
    $w = UiWidth
    $v = [char]0x2551
    function Mid([string]$t) { if ($t.Length -gt $w) { $t = $t.Substring(0, $w) }; $p = [math]::Max(0, [int][math]::Floor(($w - $t.Length) / 2)); return (' ' * $p) + $t + (' ' * [math]::Max(0, $w - $p - $t.Length)) }
    Write-Host ''
    # Градиентная рамка: фиолетовый → бирюзовый
    $cols = @('DarkMagenta', 'Magenta', 'Blue', 'Cyan', 'Cyan', 'Blue', 'Magenta', 'DarkMagenta')
    Write-Host '  ' -NoNewline; Write-Host ([char]0x2554) -ForegroundColor DarkMagenta -NoNewline
    $seg = [math]::Ceiling($w / $cols.Count)
    for ($k = 0; $k -lt $w; $k++) { Write-Host ([char]0x2550) -ForegroundColor $cols[[math]::Min($cols.Count - 1, [int][math]::Floor($k / $seg))] -NoNewline }
    Write-Host ([char]0x2557) -ForegroundColor DarkMagenta
    $title = ('' + [char]0x2591 + [char]0x2592 + [char]0x2593 + '   Ф Л Е Ш К А   М А С Т Е Р А   ' + [char]0x2593 + [char]0x2592 + [char]0x2591)
    Write-Host '  ' -NoNewline; Write-Host $v -ForegroundColor DarkMagenta -NoNewline; Write-Host (Mid $title) -ForegroundColor White -NoNewline; Write-Host $v -ForegroundColor DarkMagenta
    if ($sub) { Write-Host '  ' -NoNewline; Write-Host $v -ForegroundColor DarkMagenta -NoNewline; Write-Host (Mid $sub) -ForegroundColor Cyan -NoNewline; Write-Host $v -ForegroundColor DarkMagenta }
    Write-Host '  ' -NoNewline; Write-Host ([char]0x255A) -ForegroundColor DarkMagenta -NoNewline
    for ($k = 0; $k -lt $w; $k++) { Write-Host ([char]0x2550) -ForegroundColor $cols[[math]::Min($cols.Count - 1, [int][math]::Floor($k / $seg))] -NoNewline }
    Write-Host ([char]0x255D) -ForegroundColor DarkMagenta
    Write-Host ('   ' + (PcLine)) -ForegroundColor DarkGray
    Write-Host ''
}
function Section([string]$t) {
    $w = UiWidth
    $rest = [math]::Max(3, $w - $t.Length - 4)
    Write-Host ''
    Write-Host ('   ' + [char]0x2500 + [char]0x2500 + ' ') -ForegroundColor DarkGray -NoNewline; Write-Host $t.ToUpper() -ForegroundColor Magenta -NoNewline; Write-Host (' ' + ([string][char]0x2500 * $rest)) -ForegroundColor DarkGray
}
function Item([string]$k, [string]$t, [string]$c = 'White', [string]$hint = '') {
    $bg = 'DarkCyan'; if ($c -eq 'Green') { $bg = 'DarkGreen' } elseif ($c -eq 'DarkGray') { $bg = 'DarkBlue' }
    Write-Host '    ' -NoNewline; Write-Host " $k " -BackgroundColor $bg -ForegroundColor White -NoNewline
    Write-Host "  $t" -ForegroundColor $c -NoNewline
    if ($hint) { Write-Host "  $hint" -ForegroundColor DarkGray } else { Write-Host '' }
}
function Choose([string]$q = 'Выбери цифру') {
    Write-Host ''
    Write-Host ('   ' + [char]0x25BA + ' ') -ForegroundColor Cyan -NoNewline; Write-Host "$q и нажми Enter: " -ForegroundColor White -NoNewline
    return "$(Read-Host)".Trim()
}
function Bar([double]$part, [int]$len = 18) {
    if ($part -lt 0) { $part = 0 }; if ($part -gt 1) { $part = 1 }
    $n = [int][math]::Round($part * $len)
    $c = 'Green'; if ($part -ge 0.9) { $c = 'Red' } elseif ($part -ge 0.75) { $c = 'Yellow' }
    Write-Host ([string][char]0x2588 * $n) -ForegroundColor $c -NoNewline
    Write-Host ([string][char]0x2591 * ($len - $n)) -ForegroundColor DarkGray -NoNewline
}
$Host.UI.RawUI.WindowTitle = "Флешка мастера (версия $KitVersion)"
Set-Look
$kitDir = 'C:\MasterKit'
New-Item -ItemType Directory -Force -Path $kitDir | Out-Null
# Журнал этого запуска — только во временной папке, после отправки удаляется. На ПК клиента отчёты не храним.
$script:trFile = Join-Path $env:TEMP ('mk-run-' + [guid]::NewGuid().ToString('N') + '.txt')
try {
    Remove-Item -LiteralPath "$kitDir\speedup-log.txt" -Force -ErrorAction SilentlyContinue
    Get-ChildItem -LiteralPath $kitDir -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^(Замер|Проверка_ПК|Железо|Апгрейд)_.*\.txt$' } | Remove-Item -Force -ErrorAction SilentlyContinue
    Get-ChildItem -LiteralPath $env:TEMP -Filter 'mk-run-*.txt' -File -ErrorAction SilentlyContinue | Where-Object { $_.LastWriteTime -lt (Get-Date).AddMinutes(-5) } | Remove-Item -Force -ErrorAction SilentlyContinue
} catch {}
Start-Transcript -Path $script:trFile | Out-Null
$script:runStart = (Get-Date).AddSeconds(-5)
$undoFile = "$kitDir\undo.json"
$script:Rep = New-Object System.Collections.Generic.List[string]
function RepAdd([string]$title, $lines) { $script:Rep.Add(''); $script:Rep.Add("== $title ==") ; foreach ($l in @($lines)) { $script:Rep.Add("$l") } }
function Clean([string]$t) {
    foreach ($x in @($env:USERPROFILE, $env:USERNAME, $env:COMPUTERNAME, $env:USERDOMAIN)) { if ("$x".Length -ge 2) { $t = $t.Replace("$x", '<скрыто>') } }
    $t = $t -replace '\b([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b', '<MAC>' -replace '\b\d{1,3}(\.\d{1,3}){3}\b', '<IP>' -replace '\b[A-Z0-9]{5}(-[A-Z0-9]{5}){4}\b', '<ключ>'
    $t = $t -replace 'C:\\Users\\[^\\]+', 'C:\Users\<скрыто>'
    return $t
}
function Send-Report {
    # Отчёт уходит на бесплатный сервис заметок (paste.rs, запасной — dpaste.com), без регистрации.
    # Его может открыть любой, у кого есть ссылка, поэтому внутри только железо, замеры и что сделано —
    # без имени ПК, имён пользователей, серийников, адресов, ключа Windows и списков файлов.
    try { Stop-Transcript | Out-Null } catch {}
    Remove-Item -LiteralPath $script:trFile -Force -ErrorAction SilentlyContinue
    $done = @()
    try { foreach ($e in @(Load-Undo)) { if ($e.when -and ([datetime]$e.when) -ge $script:runStart) { $done += ($e | Select-Object * -ExcludeProperty items, oldRaw, names | ConvertTo-Json -Compress) } } } catch {}
    if (-not $script:Rep.Count -and -not $done.Count) { return }
    Write-Host ''
    if (-not (Ask 'Отправить отчёт мастеру? (без личных файлов клиента)')) { return }
    $txt = New-Object System.Collections.Generic.List[string]
    $txt.Add("Флешка мастера $KitVersion, отчёт от $(Get-Date -Format 'dd.MM.yyyy HH:mm')")
    foreach ($l in $script:Rep) { $txt.Add((Clean $l)) }
    if ($done.Count) { $txt.Add(''); $txt.Add('== Что программа изменила за этот запуск =='); foreach ($d in $done) { $txt.Add((Clean $d)) } }
    $bytes = [Text.Encoding]::UTF8.GetBytes(($txt -join "`n"))
    $link = ''
    try { [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 } catch {}
    try {
        $r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri 'https://paste.rs/' -Body $bytes -ContentType 'text/plain; charset=utf-8' -TimeoutSec 25 -ErrorAction Stop
        $u = "$($r.Content)".Trim(); if ($u -match '^https://paste\.rs/(\w+)') { $link = 'paste.rs/' + $Matches[1] }
    } catch {}
    if (-not $link) {
        try {
            $form = 'syntax=text&expiry_days=30&content=' + [uri]::EscapeDataString(($txt -join "`n"))
            $r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri 'https://dpaste.com/api/v2/' -Body ([Text.Encoding]::UTF8.GetBytes($form)) -ContentType 'application/x-www-form-urlencoded; charset=utf-8' -TimeoutSec 25 -ErrorAction Stop
            $u = "$($r.Content)".Trim(); if ($u -match '^https://dpaste\.com/(\w+)') { $link = 'dpaste.com/' + $Matches[1] }
        } catch {}
    }
    if ($link) {
        Write-Host ''
        Write-Host '    ' -NoNewline; Write-Host '  ОТЧЁТ ОТПРАВЛЕН  ' -BackgroundColor DarkGreen -ForegroundColor White -NoNewline; Write-Host '   код: ' -NoNewline; Write-Host " $link " -BackgroundColor DarkMagenta -ForegroundColor White
        Info 'Напиши этот код в чат — я прочитаю отчёт.'
    } else {
        Bad 'Отправить не получилось (нет интернета?). Вот главное — сфотографируй экран:'
        foreach ($l in ($txt | Where-Object { $_ -match '^==|\[(КРИТИЧНО|ВАЖНО)\]|Windows видит|Подходит только|состояние|Всего стоит|Плата|Модель' } | Select-Object -First 30)) { Write-Host "     $l" }
    }
    Write-Host ''; Read-Host '   Enter — закрыть' | Out-Null
}
function Finish-Run { try { Send-Report } catch {} }

function Say([string]$t)  { Write-Host ''; Write-Host ('   ' + [char]0x25BA + ' ') -ForegroundColor Magenta -NoNewline; Write-Host $t -ForegroundColor Cyan }
function Info([string]$t) { Write-Host ('     ' + [char]0x2022 + ' ') -ForegroundColor DarkGray -NoNewline; Write-Host $t }
function Good([string]$t) { Write-Host '    ' -NoNewline; Write-Host (' ' + [char]0x221A + ' ') -BackgroundColor DarkGreen -ForegroundColor White -NoNewline; Write-Host " $t" -ForegroundColor Green }
function Bad([string]$t)  { Write-Host '    ' -NoNewline; Write-Host ' ! ' -BackgroundColor DarkYellow -ForegroundColor Black -NoNewline; Write-Host " $t" -ForegroundColor Yellow }
function Ask([string]$q)  { Write-Host '    ' -NoNewline; Write-Host ' ? ' -BackgroundColor DarkMagenta -ForegroundColor White -NoNewline; Write-Host (' ' + $q.Trim() + ' ') -ForegroundColor White -NoNewline; Write-Host '[д/н]: ' -ForegroundColor Yellow -NoNewline; $a = Read-Host; return ("$a" -match '^(д|Д|l|L|y|Y)') }
function Pause-Key        { Write-Host ''; Write-Host '   ' -NoNewline; Write-Host ' Enter ' -BackgroundColor DarkBlue -ForegroundColor White -NoNewline; Write-Host '  вернуться в меню' -ForegroundColor DarkGray -NoNewline; Read-Host | Out-Null }
function SizeGB([string]$path) {
    $s = (Get-ChildItem -LiteralPath $path -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
    if (-not $s) { $s = 0 }
    return [math]::Round($s / 1GB, 2)
}
function Load-Undo { if (Test-Path $undoFile) { return @(Get-Content $undoFile -Raw | ConvertFrom-Json) } else { return @() } }
function Save-Undo($list) { ConvertTo-Json -InputObject @($list) -Depth 4 | Set-Content -Path $undoFile -Encoding UTF8 }
function Add-Undo($entry) { $l = @(Load-Undo) + $entry; Save-Undo $l }

$script:restoreDone = $false
function Make-RestorePoint {
    if ($script:restoreDone) { return }
    Say 'Точка восстановления (чтобы можно было откатить всё назад)'
    $srk = 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\SystemRestore'
    $oldFreq = $null; try { $oldFreq = (Get-ItemProperty $srk -Name SystemRestorePointCreationFrequency -ErrorAction Stop).SystemRestorePointCreationFrequency } catch {}
    $err = ''
    try {
        Enable-ComputerRestore -Drive "$env:SystemDrive\" -ErrorAction Stop
        Set-ItemProperty $srk -Name SystemRestorePointCreationFrequency -Value 0 -Type DWord -ErrorAction SilentlyContinue
        Checkpoint-Computer -Description 'Флешка мастера: перед изменениями' -RestorePointType MODIFY_SETTINGS -ErrorAction Stop -WarningAction SilentlyContinue
    } catch { $err = $_.Exception.Message }
    if ($null -eq $oldFreq) { Remove-ItemProperty $srk -Name SystemRestorePointCreationFrequency -ErrorAction SilentlyContinue } else { Set-ItemProperty $srk -Name SystemRestorePointCreationFrequency -Value $oldFreq -Type DWord -ErrorAction SilentlyContinue }
    # Проверяем, что точка правда есть (сделана за последние 30 минут)
    $rp = $null
    try { $rp = Get-ComputerRestorePoint -ErrorAction Stop | Sort-Object SequenceNumber | Select-Object -Last 1 } catch {}
    $rpTime = $null; if ($rp) { try { $rpTime = [Management.ManagementDateTimeConverter]::ToDateTime($rp.CreationTime) } catch {} }
    if ($rpTime -and $rpTime -gt (Get-Date).AddMinutes(-30)) {
        Good ("точка восстановления создана и проверена ({0:HH:mm})" -f $rpTime)
    } else {
        Bad 'Точку восстановления создать НЕ получилось.'
        if ($err) { Info $err }
        Info 'Без неё откатить через Windows будет нельзя (откат программы — пункт 5 меню — всё равно работает).'
        if (-not (Ask 'Всё равно продолжить?')) { return $false }
    }
    $script:restoreDone = $true
    return $true
}

# ========================= 1. УСКОРЕНИЕ =========================
function Speed-Up {
    if ((Make-RestorePoint) -eq $false) { return }

    Say '1/8 Состояние компьютера'
    $os = Get-CimInstance Win32_OperatingSystem
    $ramGB = [math]::Round($os.TotalVisibleMemorySize / 1MB, 1)
    $freeRam = [math]::Round($os.FreePhysicalMemory / 1MB, 1)
    Info "Windows: $($os.Caption), память: $ramGB ГБ (свободно $freeRam ГБ)"
    foreach ($d in Get-PhysicalDisk -ErrorAction SilentlyContinue) {
        $c = 'Green'; if ($d.HealthStatus -ne 'Healthy') { $c = 'Red' }
        Write-Host ("   Диск: {0} ({1}, {2:N0} ГБ) — здоровье: {3}" -f $d.FriendlyName, $d.MediaType, ($d.Size / 1GB), $d.HealthStatus) -ForegroundColor $c
    }
    $sys = Get-Volume -DriveLetter $env:SystemDrive[0]
    $freeC = [math]::Round($sys.SizeRemaining / 1GB, 1)
    Info "Свободно на диске $($env:SystemDrive): $freeC ГБ"
    if ($freeC -lt 15) { Bad 'На системном диске мало места — это сильно тормозит Windows. Помогут чистка и перенос (пункты 2-5 меню).' }
    if ($ramGB -lt 8) { Bad 'Памяти меньше 8 ГБ — для Windows 10/11 это мало, лучшее ускорение тут — докупить память.' }
    Info 'Что больше всего ест память сейчас:'
    Get-Process | Sort-Object WorkingSet64 -Descending | Select-Object -First 8 |
        ForEach-Object { Info ("  {0,-28} {1,6:N0} МБ" -f $_.ProcessName, ($_.WorkingSet64 / 1MB)) }

    Say '2/8 Автозагрузка (программы, которые стартуют вместе с Windows)'
    Info 'Откроется Диспетчер задач на вкладке «Автозагрузка».'
    Info 'Отключай ненужное (Отключить), НЕ трогай драйверы звука/видео/тачпада и антивирус.'
    if (Ask 'Открыть автозагрузку?') { Start-Process taskmgr.exe -ArgumentList '/0 /startup'; Read-Host 'Когда закончишь, нажми Enter' | Out-Null }

    Say '3/8 Временные файлы'
    $temps = @($env:TEMP, "$env:SystemRoot\Temp")
    $sz = 0; foreach ($t in $temps) { $sz += SizeGB $t }
    Info "Временных файлов: около $sz ГБ (удаляются только файлы старше 1 дня, занятые пропускаются)"
    if (Ask 'Удалить временные файлы?') {
        foreach ($t in $temps) {
            Get-ChildItem -LiteralPath $t -Recurse -Force -File -ErrorAction SilentlyContinue |
                Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-1) } |
                Remove-Item -Force -ErrorAction SilentlyContinue
        }
        Good 'временные файлы почищены'
    }
    if (Ask 'Очистить старые файлы обновлений Windows (безопасно, через DISM)?') {
        Dism.exe /Online /Cleanup-Image /StartComponentCleanup
        Good 'старые компоненты обновлений очищены'
    }
    if (Ask 'Открыть стандартную «Очистку диска» Windows (там можно выбрать корзину, эскизы и т.п.)?') {
        Start-Process cleanmgr.exe -ArgumentList "/d $($env:SystemDrive[0])" -Wait
    }

    Say '4/8 Проверка системных файлов Windows (sfc и DISM, 10-30 минут)'
    if (Ask 'Проверить и починить системные файлы?') {
        Dism.exe /Online /Cleanup-Image /RestoreHealth
        sfc.exe /scannow
        Good 'проверка закончена (результат выше)'
    }

    Say '5/8 Схема питания'
    $cur = (powercfg /getactivescheme) -join ' '
    Info "Сейчас: $cur"
    $battery = Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue
    if ($battery) { Info 'Это ноутбук: «Высокая производительность» быстрее, но батарея садится быстрее.' }
    if (Ask 'Включить схему «Высокая производительность»?') {
        if ($cur -match '([0-9a-fA-F-]{36})') { Add-Undo ([pscustomobject]@{ type = 'power'; old = $Matches[1]; when = (Get-Date).ToString('s') }) }
        powercfg /setactive SCHEME_MIN
        if ($LASTEXITCODE -eq 0) { Good 'включена «Высокая производительность» (вернуть: главное меню → 5 «Вернуть как было»)' } else { Bad 'не получилось сменить схему' }
    }

    Say '6/8 Оптимизация дисков (TRIM для SSD, дефрагментация для HDD)'
    if (Ask 'Оптимизировать диски? Windows сама выберет правильный способ для SSD и HDD') {
        Get-Volume | Where-Object { $_.DriveLetter -and $_.DriveType -eq 'Fixed' } | ForEach-Object {
            Info "Диск $($_.DriveLetter):"
            Optimize-Volume -DriveLetter $_.DriveLetter -Verbose -ErrorAction SilentlyContinue
        }
        Good 'диски оптимизированы'
    }

    Say '7/8 Проверка на вирусы (Защитник Windows)'
    $mp = Get-MpComputerStatus -ErrorAction SilentlyContinue
    if ($mp -and $mp.AntivirusEnabled) {
        if (Ask 'Обновить базы и запустить быструю проверку?') {
            Update-MpSignature -ErrorAction SilentlyContinue
            Start-MpScan -ScanType QuickScan
            $th = @(Get-MpThreatDetection -ErrorAction SilentlyContinue)
            if ($th.Count) { Bad "Найдено угроз: $($th.Count). Открой «Безопасность Windows» → Защита от вирусов → Журнал." } else { Good 'угроз не найдено' }
        }
    } else { Bad 'Защитник Windows выключен (стоит другой антивирус). Проверь им, или Emsisoft Emergency Kit из MASTER\Tools.' }

    Say '8/8 Визуальные эффекты (для слабых ПК)'
    Info 'Откроется окно «Параметры быстродействия». Выбери «Обеспечить наилучшее быстродействие»,'
    Info 'потом поставь галочку «Сглаживание неровностей экранных шрифтов», чтобы текст был красивым.'
    if (Ask 'Открыть?') { Start-Process SystemPropertiesPerformance.exe -Wait }

    Say 'Ускорение закончено. Лучше перезагрузить компьютер.'
    Pause-Key
}

# ========================= 2. ИГРЫ =========================
function Move-Games {
    Say 'Перенос игр — через сами лаунчеры (так ничего не ломается)'
    $steam = (Get-ItemProperty 'HKCU:\Software\Valve\Steam' -ErrorAction SilentlyContinue).SteamPath
    if ($steam) {
        Good "Steam найден: $steam"
        $vdf = Join-Path $steam 'steamapps\libraryfolders.vdf'
        if (Test-Path $vdf) { Select-String -Path $vdf -Pattern '"path"\s+"(.+)"' | ForEach-Object { Info ("  библиотека: " + ($_.Matches[0].Groups[1].Value -replace '\\\\', '\')) } }
        Info 'Steam: Настройки → Хранилище → «Добавить диск» (выбери новый диск) →'
        Info '       отметь игры галочками → «Переместить». Steam сам перенесёт и проверит.'
    }
    if (Test-Path "$env:ProgramData\Epic\EpicGamesLauncher") {
        Good 'Epic Games найден'
        Info 'Epic: кнопки переноса нет. Способ без перекачки:'
        Info '  1) закрой Epic; 2) перенеси папку игры на новый диск (вырезать/вставить);'
        Info '  3) открой Epic, у игры «...» → «Удалить» (на старом месте файлов уже нет, удалять нечего);'
        Info '  4) нажми «Установить» и выбери на новом диске ту папку, в которой лежит папка игры.'
        Info '     Epic проверит файлы и докачает только то, чего не хватает.'
    }
    if (Get-AppxPackage -Name 'Microsoft.GamingApp' -ErrorAction SilentlyContinue) {
        Good 'Приложение Xbox найдено'
        Info 'Xbox / Game Pass: в приложении Xbox → игра → «…» → Управление → Файлы → «Переместить».'
    }
    if (Test-Path "${env:ProgramFiles(x86)}\GOG Galaxy") {
        Good 'GOG Galaxy найден'
        Info 'GOG: перенеси папку игры, затем в Galaxy: игра → Управление установкой → Импортировать папку.'
    }
    foreach ($n in 'EA Desktop', 'Ubisoft Game Launcher', 'Battle.net') {
        $p1 = "$env:ProgramFiles\Electronic Arts\$n"; $p2 = "${env:ProgramFiles(x86)}\$n"; $p3 = "${env:ProgramFiles(x86)}\Ubisoft\$n"
        if ((Test-Path $p1) -or (Test-Path $p2) -or (Test-Path $p3)) { Good "$n найден"; Info "${n}: обычно так же — перенеси папку игры и в лаунчере укажи новую папку («Найти игру» / «Найти установленную»)." }
    }
    Info ''
    Info 'Чтобы новые игры и приложения Microsoft сразу ставились на другой диск — открою «Где сохраняется новое содержимое».'
    if (Ask 'Открыть?') { Start-Process 'ms-settings:savelocations' }
    Info 'Игра без лаунчера? Перенеси её пунктом 3 меню (вставь путь к папке игры).'
    Pause-Key
}

# ========================= 3. ПРОГРАММЫ (папка со ссылкой) =========================
$forbidden = @($env:SystemRoot, "$env:SystemDrive\Users", $env:ProgramFiles, ${env:ProgramFiles(x86)}, $env:ProgramData,
               "$env:ProgramFiles\WindowsApps", "$env:ProgramFiles\Common Files", "${env:ProgramFiles(x86)}\Common Files",
               "$env:ProgramFiles\Windows Defender", "$env:SystemDrive\")
function Get-Programs {
    $keys = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*'
    Get-ItemProperty $keys -ErrorAction SilentlyContinue |
        Where-Object { $_.DisplayName -and $_.InstallLocation -and (Test-Path -LiteralPath $_.InstallLocation.Trim('"')) } |
        ForEach-Object { [pscustomobject]@{ Name = $_.DisplayName; Path = $_.InstallLocation.Trim('"').TrimEnd('\'); MB = [int]($_.EstimatedSize / 1024) } } |
        Where-Object { $_.Path.Length -gt 3 -and $_.Path -like "$env:SystemDrive\*" } |
        Sort-Object MB -Descending | Group-Object Path | ForEach-Object { $_.Group[0] }
}
function Pick-TargetDrive([double]$needGB, [string]$srcDrive) {
    $vols = @(Get-Volume | Where-Object { $_.DriveLetter -and $_.DriveType -eq 'Fixed' -and "$($_.DriveLetter):" -ne $srcDrive -and $_.FileSystem -eq 'NTFS' })
    if (-not $vols.Count) { Bad 'Нет другого внутреннего диска с NTFS.'; return $null }
    foreach ($v in $vols) { Info ("  {0}:  {1}  свободно {2:N1} ГБ из {3:N0}" -f $v.DriveLetter, $v.FileSystemLabel, ($v.SizeRemaining / 1GB), ($v.Size / 1GB)) }
    $l = (Read-Host 'Буква диска, куда переносить').Trim().TrimEnd(':').ToUpper()
    $v = $vols | Where-Object { "$($_.DriveLetter)" -eq $l } | Select-Object -First 1
    if (-not $v) { Bad 'Такого диска нет в списке.'; return $null }
    if ($v.SizeRemaining / 1GB -lt ($needGB * 1.1 + 1)) { Bad 'На этом диске не хватает места.'; return $null }
    return $l
}
$skipPattern = 'driver|драйвер|realtek|nvidia|amd software|radeon|intel\(|intel |microsoft|windows|defender|antivir|антивирус|kaspersky|касперск|eset|avast|avg |norton|mcafee|bitdefender|malwarebytes|dr\.?web|360 total|visual c\+\+|\.net|runtime|directx|vcredist|java|onedrive|office|vpn|anydesk|teamviewer|rustdesk|bios|chipset|firmware|synaptics|elan|logitech g hub|razer|corsair|asus|msi center|dragon center|armoury|lenovo vantage|hp support|dell'
function Why-Skip($p) {
    foreach ($f in $forbidden) { if ($f -and ($p.Path.TrimEnd('\') -ieq $f.TrimEnd('\'))) { return 'это системная папка целиком' } }
    if ($p.Path -like "$env:SystemRoot\*") { return 'лежит внутри Windows' }
    if ($p.Name -imatch $skipPattern) { return 'драйвер, антивирус, системная или фирменная программа — их не переносят' }
    if ($script:svcPaths | Where-Object { $_ -like "*$($p.Path)\*" }) { return 'у программы есть служба Windows — после переноса может не запуститься' }
    $it = Get-Item -LiteralPath $p.Path -Force -ErrorAction SilentlyContinue
    if ($it -and ($it.Attributes -band [IO.FileAttributes]::ReparsePoint)) { return 'уже перенесена' }
    return $null
}
function Move-OneFolder([string]$src, [string]$t) {
    $dst = "${t}:\Перенесено" + $src.Substring(2)
    $bak = "$src.backup_master"
    if (Test-Path -LiteralPath $dst) { Bad "Папка $dst уже есть. Пропускаю $src."; return }
    if (Test-Path -LiteralPath $bak) { Bad "Уже есть резервная копия $bak. Пропускаю (разберись: главное меню → 5)."; return }
    $running = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path -like "$src\*" })
    if ($running.Count) {
        Bad ('Сейчас запущено: ' + (($running | Select-Object -ExpandProperty ProcessName -Unique) -join ', ') + '. Закрой и нажми Enter.')
        Read-Host | Out-Null
        $running = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path -like "$src\*" })
        if ($running.Count) { Bad "Всё ещё запущено. $src пропускаю, ничего не тронуто."; return }
    }
    Info "Копирую $src → $dst ..."
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    robocopy "$src" "$dst" /E /COPYALL /DCOPY:DAT /XJ /R:1 /W:1 /NFL /NDL /NP | Out-Null
    if ($LASTEXITCODE -ge 8) { Bad "Ошибка копирования (код $LASTEXITCODE). Оригинал не тронут. Копию $dst можно удалить."; return }
    $a = Get-ChildItem -LiteralPath $src -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
    $b = Get-ChildItem -LiteralPath $dst -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
    if ($a.Count -ne $b.Count -or $a.Sum -ne $b.Sum) { Bad "Копия не совпала ($($a.Count) / $($b.Count) файлов). Оригинал не тронут."; return }
    try { Rename-Item -LiteralPath $src -NewName (Split-Path $bak -Leaf) -ErrorAction Stop }
    catch { Bad "Оригинал занят, переименовать не вышло. Ничего не изменено, копия лежит в $dst."; return }
    cmd.exe /c mklink /J "$src" "$dst" | Out-Null
    if (-not (Test-Path -LiteralPath $src)) {
        Rename-Item -LiteralPath $bak -NewName (Split-Path $src -Leaf)
        Bad 'Ссылка не создалась. Вернул как было.'; return
    }
    Add-Undo ([pscustomobject]@{ type = 'junction'; src = $src; dst = $dst; bak = $bak; when = (Get-Date).ToString('s') })
    Good "перенесено: $src → ${t}: ($($b.Count) файлов, проверено)"
}
function Move-Program {
    Say 'Перенос программ на другой диск — БЕЗ переустановки'
    Write-Host '   Как это работает: папка программы копируется на новый диск, копия проверяется,' -ForegroundColor White
    Write-Host '   а на старом месте остаётся «ссылка». Программа и ярлыки работают как раньше.' -ForegroundColor White
    Write-Host '   Старая папка не удаляется, а становится резервной копией, пока ты не проверишь программу.' -ForegroundColor White
    Info 'Ищу программы...'
    $script:svcPaths = @(Get-CimInstance Win32_Service -ErrorAction SilentlyContinue | ForEach-Object { $_.PathName })
    $ok = @(); $skip = @()
    foreach ($p in Get-Programs) { $why = Why-Skip $p; if ($why) { $skip += [pscustomobject]@{ P = $p; Why = $why } } else { $ok += $p } }
    if ($skip.Count) {
        Write-Host ''; Write-Host '   Эти НЕ переношу (чтобы ничего не сломать):' -ForegroundColor Yellow
        foreach ($x in $skip) { Info ("  - {0} — {1}" -f $x.P.Name, $x.Why) }
    }
    Info 'Приложения из Microsoft Store переносятся кнопкой Windows: Параметры → Приложения → приложение → «Переместить».'
    if (-not $ok.Count) { Bad 'Программ, которые можно безопасно перенести, не нашлось.'; Pause-Key; return }
    Write-Host ''; Write-Host '   Можно перенести:' -ForegroundColor Green
    for ($i = 0; $i -lt $ok.Count; $i++) { Info ("{0,2}) {1}  —  {2}  ({3:N0} МБ)" -f ($i + 1), $ok[$i].Name, $ok[$i].Path, $ok[$i].MB) }
    Info 'Напиши номера через запятую (например 1,3,5), «все» — перенести все,'
    Info 'или вставь путь к папке (игра без лаунчера). Enter — выход.'
    $ans = (Read-Host 'Что переносим').Trim()
    if (-not $ans) { return }
    $sel = @()
    if ($ans -imatch '^(все|всі|all)$') { $sel = $ok }
    elseif ($ans -match '^[\d,\s]+$') { foreach ($n in ($ans -split '[,\s]+' | Where-Object { $_ })) { if ([int]$n -ge 1 -and [int]$n -le $ok.Count) { $sel += $ok[[int]$n - 1] } } }
    else {
        $path = $ans.Trim('"').TrimEnd('\')
        if (-not (Test-Path -LiteralPath $path -PathType Container)) { Bad 'Папка не найдена.'; Pause-Key; return }
        $one = [pscustomobject]@{ Name = (Split-Path $path -Leaf); Path = $path; MB = 0 }
        $why = Why-Skip $one
        if ($why) { Bad "Эту папку не переношу: $why"; Pause-Key; return }
        $sel = @($one)
    }
    if (-not $sel.Count) { Bad 'Ничего не выбрано.'; Pause-Key; return }
    $gb = 0; foreach ($p in $sel) { $gb += SizeGB $p.Path }
    Info ("Выбрано: {0} шт., всего около {1:N1} ГБ" -f $sel.Count, $gb)
    $t = Pick-TargetDrive $gb $env:SystemDrive
    if (-not $t) { Pause-Key; return }
    Info "Перенесу на диск ${t}: в папку ${t}:\Перенесено. Ничего не удаляется."
    if (-not (Ask 'Переносить?')) { return }
    if ((Make-RestorePoint) -eq $false) { return }
    foreach ($p in $sel) { Move-OneFolder $p.Path $t }
    Write-Host ''
    Good 'Готово. Теперь запусти перенесённые программы и проверь, что работают.'
    Info 'Всё работает → главное меню → 5 «Вернуть как было» → «удалить резервную копию» (только тогда освободится место на C:).'
    Info 'Что-то не так → главное меню → 5 «Вернуть как было».'
    Pause-Key
}

# ========================= 4. ПАПКИ ПОЛЬЗОВАТЕЛЯ =========================
function Move-UserFolders {
    Say 'Перенос папок «Рабочий стол», «Документы», «Загрузки» и т.д.'
    Info 'Делается стандартной кнопкой Windows — это самый правильный способ.'
    Info 'Откроется окно свойств папки: вкладка «Расположение» → «Переместить» → выбери папку на новом диске'
    Info '(например D:\Документы) → ОК → «Да» на вопрос о переносе файлов.'
    Info 'Важно: выбирай НОВУЮ пустую папку, а не корень диска D:\ целиком.'
    $map = [ordered]@{ '1' = @('Рабочий стол', 'Desktop'); '2' = @('Документы', 'MyDocuments'); '3' = @('Загрузки', 'Downloads'); '4' = @('Изображения', 'MyPictures'); '5' = @('Видео', 'MyVideos'); '6' = @('Музыка', 'MyMusic') }
    foreach ($k in $map.Keys) { Info "$k) $($map[$k][0])" }
    $c = Read-Host 'Номер папки (Enter — выход)'
    if (-not $map.Contains($c)) { return }
    if ($map[$c][1] -eq 'Downloads') { $path = (New-Object -ComObject Shell.Application).NameSpace('shell:Downloads').Self.Path }
    else { $path = [Environment]::GetFolderPath($map[$c][1]) }
    Info "Сейчас: $path  ($(SizeGB $path) ГБ)"
    (New-Object -ComObject Shell.Application).NameSpace($path).Self.InvokeVerb('properties')
    Read-Host 'Когда закончишь в окне свойств, нажми Enter' | Out-Null
}

# ========================= 5. WINDOWS ЦЕЛИКОМ =========================
function Move-Windows {
    Say 'Перенос самой Windows на другой диск (например, на новый SSD)'
    Write-Host '   Windows нельзя переносить копированием файлов — только клонированием всего диска.' -ForegroundColor White
    Write-Host '   Делается с флешки программой Rescuezilla. Сначала проверю, всё ли готово.' -ForegroundColor White
    $sysPart = Get-Partition -DriveLetter $env:SystemDrive[0]
    $sysDisk = Get-Disk -Number $sysPart.DiskNumber
    $used = 0
    foreach ($p in Get-Partition -DiskNumber $sysDisk.Number) { $v = Get-Volume -Partition $p -ErrorAction SilentlyContinue; if ($v) { $used += ($v.Size - $v.SizeRemaining) } else { $used += $p.Size } }
    Info ("Диск с Windows: №{0} {1}, {2:N0} ГБ, занято около {3:N0} ГБ" -f $sysDisk.Number, $sysDisk.FriendlyName, ($sysDisk.Size / 1GB), ($used / 1GB))
    foreach ($d in Get-Disk | Where-Object { $_.Number -ne $sysDisk.Number -and $_.BusType -ne 'USB' }) {
        $ok = 'хватит'; if ($d.Size -lt $sysDisk.Size) { $ok = 'МЕНЬШЕ старого: нужно сначала уменьшить раздел C: или Rescuezilla сам подгонит, если занятое влезает' }
        Info ("Другой диск: №{0} {1}, {2:N0} ГБ — {3}" -f $d.Number, $d.FriendlyName, ($d.Size / 1GB), $ok)
    }
    $bl = Get-BitLockerVolume -MountPoint $env:SystemDrive -ErrorAction SilentlyContinue
    if ($bl -and $bl.ProtectionStatus -eq 'On') {
        Bad 'Диск C: зашифрован BitLocker. Перед клонированием защиту надо приостановить, иначе новый диск попросит ключ восстановления.'
        if (Ask 'Приостановить BitLocker до двух перезагрузок? (потом он включится сам)') { Suspend-BitLocker -MountPoint $env:SystemDrive -RebootCount 2 | Out-Null; Good 'BitLocker приостановлен' }
    }
    Info ''
    Info 'Порядок:'
    Info ' 1) Подключи новый диск (в ноутбук с одним слотом — через USB-переходник).'
    Info ' 2) ВНИМАНИЕ: всё на новом диске будет стёрто. Сохрани с него нужное.'
    Info ' 3) Загрузись с флешки мастера → Rescuezilla → «Clone».'
    Info ' 4) Источник: старый диск с Windows. Назначение: новый диск. Смотри на размеры и названия!'
    Info ' 5) После клонирования выключи ПК, поставь новый диск (или выбери его в BIOS первым).'
    Info ' 6) Проверь, что Windows грузится с нового диска и всё на месте.'
    Info ' 7) Только после этого старый диск можно очистить (Управление дисками).'
    Pause-Key
}

# ========================= 6/7. ОТКАТ И РЕЗЕРВНЫЕ КОПИИ =========================
function Undo-Menu {
    Say 'Вернуть как было / удалить проверенные резервные копии'
    $list = @(Load-Undo)
    if (-not $list.Count) { Info 'Изменений, которые можно откатить, нет. Остальное откатывается точкой восстановления (rstrui).'; if (Ask 'Открыть восстановление системы?') { Start-Process rstrui.exe }; Pause-Key; return }
    for ($i = 0; $i -lt $list.Count; $i++) {
        $e = $list[$i]
        if ($e.type -eq 'power') { Info ("{0}) Схема питания (было {1}), {2}" -f ($i + 1), $e.old, $e.when) }
        elseif ($e.type -eq 'visual') { Info ("{0}) Визуальные эффекты, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'faststart') { Info ("{0}) Быстрый запуск Windows, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'startupapp') { Info ("{0}) Автозагрузка: выключено программ {1}, {2}" -f ($i + 1), @($e.items).Count, $e.when) }
        elseif ($e.type -eq 'unletter') { Info ("{0}) Убрана буква {1}: у служебного раздела, {2}" -f ($i + 1), $e.old, $e.when) }
        elseif ($e.type -eq 'shellfolder') { Info ("{0}) Папка «{1}» перенесена на {2}, {3}" -f ($i + 1), $e.title, $e.new, $e.when) }
        elseif ($e.type -eq 'ahci') { Info ("{0}) Подготовка к AHCI, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'bcdtimeout') { Info ("{0}) Меню выбора системы (было {1} сек), {2}" -f ($i + 1), $e.old, $e.when) }
        elseif ($e.type -eq 'bcd') { Info ("{0}) Лимит памяти/процессоров ({1}), {2}" -f ($i + 1), $e.old, $e.when) }
        elseif ($e.type -eq 'letter') { Info ("{0}) Буква диска {1}: → {2}: , {3}" -f ($i + 1), $e.old, $e.new, $e.when) }
        elseif ($e.type -eq 'pagefile') { Info ("{0}) Файл подкачки (было: автоматически = {1}), {2}" -f ($i + 1), $e.old, $e.when) }
        elseif ($e.type -eq 'service') { Info ("{0}) Служба {1} (было {2}), {3}" -f ($i + 1), $e.name, $e.old, $e.when) }
        else { Info ("{0}) Перенос: {1} → {2}, {3}" -f ($i + 1), $e.src, $e.dst, $e.when) }
    }
    $n = Read-Host 'Номер (Enter — выход)'
    if (-not ($n -match '^\d+$') -or [int]$n -lt 1 -or [int]$n -gt $list.Count) { return }
    $e = $list[[int]$n - 1]
    if ($e.type -eq 'faststart') {
        if (Ask 'Вернуть быстрый запуск как было?') {
            $pk = 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power'
            if ([int]$e.hb -ge 0) { Set-ItemProperty $pk -Name HiberbootEnabled -Value ([int]$e.hb) -Type DWord } else { Remove-ItemProperty $pk -Name HiberbootEnabled -ErrorAction SilentlyContinue }
            if (-not $e.hib) { powercfg /hibernate off 2>$null | Out-Null }
            $sk = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Serialize'
            if ($null -eq $e.delay) { Remove-ItemProperty $sk -Name StartupDelayInMSec -ErrorAction SilentlyContinue } else { Set-ItemProperty $sk -Name StartupDelayInMSec -Value ([int]$e.delay) -Type DWord }
            Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list
        }
        Pause-Key; return
    }
    if ($e.type -eq 'startupapp') {
        if (Ask 'Вернуть автозапуск этих программ?') {
            foreach ($it in @($e.items)) {
                if ("$($it.old)") { $b = [byte[]]@(for ($j = 0; $j -lt "$($it.old)".Length; $j += 2) { [Convert]::ToByte("$($it.old)".Substring($j, 2), 16) }); Set-ItemProperty $it.key -Name $it.name -Value $b -Type Binary }
                else { Remove-ItemProperty $it.key -Name $it.name -ErrorAction SilentlyContinue }
            }
            Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list
        }
        Pause-Key; return
    }
    if ($e.type -eq 'unletter') {
        if (Ask "Вернуть букву $($e.old): служебному разделу?") { try { Add-PartitionAccessPath -DiskNumber ([int]$e.disk) -PartitionNumber ([int]$e.part) -AccessPath "$($e.old):\" -ErrorAction Stop; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list } catch { Bad "Не получилось: $($_.Exception.Message)" } }
        Pause-Key; return
    }
    if ($e.type -eq 'shellfolder') {
        Info "Папка «$($e.title)» сейчас: $($e.new). Было: $($e.oldPath)."
        Info 'Файлы, которые появились на новом месте после переноса, останутся там.'
        if (Ask 'Вернуть папку на старое место?') {
            $k = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders'
            foreach ($n in @($e.names)) { Set-ItemProperty $k -Name $n -Value $e.oldRaw -Type ExpandString }
            if ($e.bak -and (Test-Path -LiteralPath $e.bak) -and -not (Test-Path -LiteralPath $e.oldPath)) { Rename-Item -LiteralPath $e.bak -NewName (Split-Path $e.oldPath -Leaf) -ErrorAction SilentlyContinue }
            Stop-Process -Name explorer -Force -ErrorAction SilentlyContinue
            Good 'вернул (Проводник перезапустился)'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list
        }
        Pause-Key; return
    }
    if ($e.type -eq 'ahci') {
        Bad 'Сначала в BIOS должен стоять SATA Mode = IDE, иначе Windows не запустится!'
        if (Ask 'В BIOS сейчас IDE? Вернуть как было?') { Set-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Services\storahci' -Name Start -Value ([int]$e.old) -Type DWord; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    if ($e.type -eq 'bcdtimeout') {
        if (Ask 'Вернуть прежнее время меню выбора системы?') { bcdedit /timeout ([int]$e.old) | Out-Null; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    if ($e.type -eq 'visual') {
        if (Ask 'Вернуть эффекты как было?') { Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\VisualEffects' -Name VisualFXSetting -Value ([int]$e.old) -Type DWord; Good 'вернул (после перезагрузки)'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    if ($e.type -eq 'bcd') {
        if (Ask 'Вернуть лимит как было?') { foreach ($kv in ("$($e.old)" -split ';' | Where-Object { $_ })) { $k, $v = $kv -split '=', 2; bcdedit /set '{current}' $k $v | Out-Null }; Good 'вернул (после перезагрузки)'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    if ($e.type -eq 'letter') {
        if (Ask "Вернуть букву $($e.new): обратно на $($e.old):?") {
            if (Get-Volume -DriveLetter $e.old -ErrorAction SilentlyContinue) { Bad "Буква $($e.old): сейчас занята другим диском." }
            else { Set-Partition -DriveLetter $e.new -NewDriveLetter $e.old -ErrorAction SilentlyContinue; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        }
        Pause-Key; return
    }
    if ($e.type -eq 'pagefile') {
        if (Ask 'Вернуть прежнюю настройку файла подкачки?') { Set-CimInstance -InputObject (Get-CimInstance Win32_ComputerSystem) -Property @{ AutomaticManagedPagefile = [bool]$e.old } -ErrorAction SilentlyContinue; Good 'вернул (после перезагрузки)'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    if ($e.type -eq 'service') {
        if (Ask "Вернуть службу $($e.name) как было?") { Set-Service -Name $e.name -StartupType $e.old -ErrorAction SilentlyContinue; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    if ($e.type -eq 'power') {
        if (Ask 'Вернуть прежнюю схему питания?') { powercfg /setactive $e.old; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
        Pause-Key; return
    }
    Info '1 — Вернуть как было (папка снова на старом диске)'
    Info '2 — Всё работает: удалить резервную копию и освободить место'
    $c = Read-Host 'Выбор'
    if ($c -eq '1') {
        if (-not (Test-Path -LiteralPath $e.bak)) { Bad 'Резервной копии уже нет — вернуть можно только скопировав папку обратно вручную.'; Pause-Key; return }
        cmd.exe /c rmdir "$($e.src)"
        Rename-Item -LiteralPath $e.bak -NewName (Split-Path $e.src -Leaf)
        Good "вернул $($e.src). Копия на новом диске осталась: $($e.dst) — удали её сам, если не нужна."
        $list = @($list | Where-Object { $_.src -ne $e.src }); Save-Undo $list
    } elseif ($c -eq '2') {
        if (Ask "Точно удалить $($e.bak)? Программа работает с нового диска?") {
            Remove-Item -LiteralPath $e.bak -Recurse -Force
            Good 'резервная копия удалена, место освобождено'
            $list = @($list | Where-Object { $_.src -ne $e.src }); Save-Undo $list
        }
    }
    Pause-Key
}


# ---- Лишнее в автозагрузке (то же, что «Отключить» в Диспетчере задач) ----
function Get-JunkStartup {
    $pat = 'Steam|EpicGames|Discord|Spotify|Skype|Teams|uTorrent|BitTorrent|qBittorrent|Origin|EADesktop|EA Desktop|Battle\.net|Ubisoft|Uplay|GalaxyClient|BrowserAssistant|Browser Assistant|BrowserAutoLaunch|EdgeAutoLaunch|YandexBrowser|AdobeGCInvoker|Adobe Creative Cloud|CCleaner|iTunesHelper|Lightshot|Zoom'
    $res = @()
    foreach ($h in 'HKCU', 'HKLM') {
        foreach ($sub in 'Run', 'Run32') {
            $runKey = "${h}:\Software\Microsoft\Windows\CurrentVersion\Run"
            if ($sub -eq 'Run32') { $runKey = "${h}:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Run" }
            $props = Get-ItemProperty $runKey -ErrorAction SilentlyContinue
            if (-not $props) { continue }
            foreach ($pp in ($props.PSObject.Properties | Where-Object { $_.Name -notmatch '^PS(Path|ParentPath|ChildName|Drive|Provider)$' })) {
                if ("$($pp.Name) $($pp.Value)" -notmatch $pat) { continue }
                $ak = "${h}:\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\$sub"
                $cur = $null; try { $cur = (Get-ItemProperty $ak -Name $pp.Name -ErrorAction Stop).($pp.Name) } catch {}
                if ($cur -and ($cur[0] -band 1)) { continue }
                $old = ''; if ($cur) { $old = ($cur | ForEach-Object { $_.ToString('X2') }) -join '' }
                $res += [pscustomobject]@{ key = $ak; name = $pp.Name; old = $old }
            }
        }
    }
    return $res
}

# ========================= 8. ПРОВЕРКА ПК =========================
# ========================= ЗАМЕР «БЫЛО / СТАЛО» (только смотрит, ничего не меняет) =========================
function Get-WinsatMBs([string[]]$a) {
    try {
        $o = (& "$env:SystemRoot\System32\WinSAT.exe" @a 2>$null) -join "`n"
        $m = [regex]::Matches($o, '([\d]+(?:\.\d+)?)\s*MB/s')
        if ($m.Count) { return [math]::Round([double]::Parse($m[$m.Count - 1].Groups[1].Value, [Globalization.CultureInfo]::InvariantCulture)) }
    } catch {}
    return 0
}
function Get-ActiveStartupCount {
    $n = 0
    foreach ($h in 'HKCU', 'HKLM') {
        foreach ($sub in 'Run', 'Run32') {
            $runKey = "${h}:\Software\Microsoft\Windows\CurrentVersion\Run"
            if ($sub -eq 'Run32') { $runKey = "${h}:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Run" }
            $props = Get-ItemProperty $runKey -ErrorAction SilentlyContinue
            if (-not $props) { continue }
            foreach ($pp in ($props.PSObject.Properties | Where-Object { $_.Name -notmatch '^PS(Path|ParentPath|ChildName|Drive|Provider)$' })) {
                $cur = $null; try { $cur = (Get-ItemProperty "${h}:\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\$sub" -Name $pp.Name -ErrorAction Stop).($pp.Name) } catch {}
                if ($cur -and ($cur[0] -band 1)) { continue }
                $n++
            }
        }
    }
    foreach ($dir in @([Environment]::GetFolderPath('Startup'), [Environment]::GetFolderPath('CommonStartup'))) {
        foreach ($f in (Get-ChildItem -LiteralPath $dir -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -ne 'desktop.ini' })) {
            $off = $false
            foreach ($h in 'HKCU', 'HKLM') { try { $c = (Get-ItemProperty "${h}:\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\StartupFolder" -Name $f.Name -ErrorAction Stop).($f.Name); if ($c -and ($c[0] -band 1)) { $off = $true } } catch {} }
            if (-not $off) { $n++ }
        }
    }
    return $n
}
function Get-Health {
    $bad = @(Get-CimInstance Win32_PnPEntity -ErrorAction SilentlyContinue | Where-Object { $_.ConfigManagerErrorCode -and $_.ConfigManagerErrorCode -ne 22 } | ForEach-Object { $_.Name })
    $net = $false
    try { $net = [bool](Get-NetAdapter -Physical -ErrorAction Stop | Where-Object { $_.Status -eq 'Up' }) } catch {}
    if ($net) { try { $net = [bool](Test-Connection 8.8.8.8 -Count 1 -Quiet -ErrorAction Stop) -or [bool](Test-Connection 1.1.1.1 -Count 1 -Quiet -ErrorAction Stop) } catch {} }
    $audio = [bool](Get-CimInstance Win32_SoundDevice -ErrorAction SilentlyContinue | Where-Object { $_.StatusInfo -ne 4 -and $_.Status -eq 'OK' })
    $video = [bool](Get-CimInstance Win32_VideoController -ErrorAction SilentlyContinue | Where-Object { $_.Name -notmatch 'Basic Display|Базовый видеоадаптер|Microsoft Basic' -and $_.Status -eq 'OK' })
    return [pscustomobject]@{ badDev = ($bad -join '; '); badN = $bad.Count; net = $net; audio = $audio; video = $video }
}
# Свои изменения программы — безопасный откат без вопросов
function Undo-Auto {
    $list = @(Load-Undo); $keep = @()
    foreach ($e in $list) {
        $done = $true
        switch ($e.type) {
            'power' { powercfg /setactive $e.old 2>$null | Out-Null }
            'visual' { Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\VisualEffects' -Name VisualFXSetting -Value ([int]$e.old) -Type DWord -ErrorAction SilentlyContinue }
            'startupapp' { foreach ($it in @($e.items)) { if ("$($it.old)") { $b = [byte[]]@(for ($j = 0; $j -lt "$($it.old)".Length; $j += 2) { [Convert]::ToByte("$($it.old)".Substring($j, 2), 16) }); Set-ItemProperty $it.key -Name $it.name -Value $b -Type Binary } else { Remove-ItemProperty $it.key -Name $it.name -ErrorAction SilentlyContinue } } }
            'faststart' { $pk = 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power'; if ([int]$e.hb -ge 0) { Set-ItemProperty $pk -Name HiberbootEnabled -Value ([int]$e.hb) -Type DWord } else { Remove-ItemProperty $pk -Name HiberbootEnabled -ErrorAction SilentlyContinue }; if (-not $e.hib) { powercfg /hibernate off 2>$null | Out-Null } }
            'bcdtimeout' { bcdedit /timeout ([int]$e.old) | Out-Null }
            default { $done = $false }
        }
        if (-not $done) { $keep += $e }
    }
    Save-Undo $keep
}
# Страховка: среда восстановления Windows включена — если Windows 2 раза не запустится, сама откроет восстановление
function Ensure-Recovery {
    reagentc.exe /enable 2>$null | Out-Null
    bcdedit /set '{current}' recoveryenabled Yes 2>$null | Out-Null
    $info = (reagentc.exe /info 2>$null) -join ' '
    if ($info -match 'Enabled|Включено|Увімкнено') { Good 'страховка включена: если Windows не запустится 2 раза подряд, она сама откроет восстановление' ; return $true }
    Bad 'Среду восстановления Windows включить не получилось.'
    Info 'Если Windows вдруг не запустится: загрузись с этой флешки → установка Windows → «Восстановление системы» → «Восстановление системы» (точка от сегодня).'
    return $false
}
# Автозапуск проверки после перезагрузки — без окна «Разрешить?»
function Register-AfterCheck {
    try {
        Copy-Item -LiteralPath $PSCommandPath -Destination "$kitDir\Zamer.ps1" -Force
        $act = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$kitDir\Zamer.ps1`" -Zamer"
        $trg = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"; $trg.Delay = 'PT40S'
        $pr = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Highest
        Register-ScheduledTask -TaskName 'MasterKitZamer' -Action $act -Trigger $trg -Principal $pr -Force -ErrorAction Stop | Out-Null
        return $true
    } catch {
        try { Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name 'MasterKitZamer' -Value ("powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$kitDir\Zamer.ps1`" -Zamer") -ErrorAction Stop; return $true } catch { return $false }
    }
}
# Проверка «всё ли цело» после перезагрузки и самопочинка
function After-Check($do) {
    Say 'Проверяю, что всё работает (сеть, звук, видео, устройства, ошибки)'
    $h = Get-Health
    $since = [datetime]$do.when
    $crash = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; Id = 41, 1001, 6008; StartTime = $since } -ErrorAction SilentlyContinue | Where-Object { $_.Id -ne 1001 -or $_.ProviderName -match 'BugCheck' })
    $oldBad = @("$($do.badDev)" -split '; ' | Where-Object { $_ })
    $newBad = @("$($h.badDev)" -split '; ' | Where-Object { $_ -and $oldBad -notcontains $_ })
    $probs = @()
    if ($do.net -and -not $h.net) { $probs += 'пропал интернет' }
    if ($do.audio -and -not $h.audio) { $probs += 'пропал звук' }
    if ($do.video -and -not $h.video) { $probs += 'слетел драйвер видеокарты' }
    if ($newBad.Count) { $probs += ('новые устройства с ошибкой: ' + ($newBad -join ', ')) }
    if ($crash.Count) { $probs += "были сбои/синий экран: $($crash.Count)" }
    if (-not $probs.Count) { Good 'всё в порядке: ничего не сломалось'; return }
    foreach ($p in $probs) { Bad $p }
    Say 'Чиню сам'
    if ($newBad.Count -or ($do.audio -and -not $h.audio) -or ($do.video -and -not $h.video)) {
        pnputil.exe /scan-devices 2>$null | Out-Null
        Get-PnpDevice -PresentOnly -ErrorAction SilentlyContinue | Where-Object { $_.Status -eq 'Error' } | ForEach-Object { Disable-PnpDevice -InstanceId $_.InstanceId -Confirm:$false -ErrorAction SilentlyContinue; Enable-PnpDevice -InstanceId $_.InstanceId -Confirm:$false -ErrorAction SilentlyContinue }
    }
    if ($do.net -and -not $h.net) { ipconfig /flushdns | Out-Null; Get-NetAdapter -Physical -ErrorAction SilentlyContinue | Where-Object { $_.Status -ne 'Up' -and $_.Status -ne 'Disconnected' } | Restart-NetAdapter -Confirm:$false -ErrorAction SilentlyContinue; Start-Sleep -Seconds 8 }
    Undo-Auto; Good 'свои настройки программа вернула как было (на всякий случай)'
    $h2 = Get-Health
    $still = @()
    if ($do.net -and -not $h2.net) { $still += 'интернет' }
    if ($do.audio -and -not $h2.audio) { $still += 'звук' }
    if ($do.video -and -not $h2.video) { $still += 'видео' }
    if (@("$($h2.badDev)" -split '; ' | Where-Object { $_ -and $oldBad -notcontains $_ }).Count) { $still += 'устройства' }
    if (-not $still.Count) { Good 'починил: всё снова работает'; return }
    Bad ("Само не починилось: {0}. Скорее всего виноват новый драйвер." -f ($still -join ', '))
    Info 'Надёжно: откат к точке восстановления от сегодня (вернёт драйверы и настройки, файлы не трогает).'
    if (Ask '   Откатить к точке восстановления сейчас?') { Start-Process rstrui.exe }
}

function Measure-PC {
    Info 'Замеряю (около минуты, ничего не трогай)...'
    $r = [ordered]@{ when = (Get-Date).ToString('s'); boot = 0; bootAt = ''; ramGB = 0; freeGB = 0; disk = 0; mem = 0; cpu = 0; start = 0; procs = 0; badDev = ''; net = $false; audio = $false; video = $false }
    try {
        $ev = Get-WinEvent -FilterHashtable @{ LogName = 'Microsoft-Windows-Diagnostics-Performance/Operational'; Id = 100 } -MaxEvents 1 -ErrorAction Stop
        $d = ([xml]$ev.ToXml()).Event.EventData.Data
        $mp = ($d | Where-Object { $_.Name -eq 'MainPathBootTime' }).'#text'
        if ($mp) { $r.boot = [math]::Round([int64]$mp / 1000, 1) }
        $r.bootAt = $ev.TimeCreated.ToString('s')
    } catch {}
    $os = Get-CimInstance Win32_OperatingSystem
    $r.ramGB = [math]::Round($os.TotalVisibleMemorySize / 1MB, 1)
    $r.freeGB = [math]::Round($os.FreePhysicalMemory / 1MB, 1)
    Info '  диск...'; $r.disk = Get-WinsatMBs @('disk', '-seq', '-read', '-drive', $env:SystemDrive.Substring(0, 1))
    Info '  память...'; $r.mem = Get-WinsatMBs @('mem')
    Info '  процессор...'
    $sw = [Diagnostics.Stopwatch]::StartNew(); $x = 0.0
    for ($i = 1; $i -le 1500000; $i++) { $x += [math]::Sqrt($i) }
    $sw.Stop(); $r.cpu = [math]::Round($sw.Elapsed.TotalSeconds, 1)
    $r.start = Get-ActiveStartupCount
    $r.procs = @(Get-Process).Count
    $h = Get-Health; $r.badDev = $h.badDev; $r.net = $h.net; $r.audio = $h.audio; $r.video = $h.video
    return [pscustomobject]$r
}
function Save-ZamerDo {
    $f = "$kitDir\zamer-do.json"
    if ((Test-Path $f) -and (Get-Item $f).LastWriteTime -gt (Get-Date).AddDays(-7)) { Info 'Замер «было» уже есть — оставляю его.'; return }
    Say 'Замер «было» (до ускорения)'
    Measure-PC | ConvertTo-Json | Set-Content -Path $f -Encoding UTF8
    Good 'замер «было» сохранён'
}
function Show-Zamer {
    Banner 'Замер: было / стало'
    $f = "$kitDir\zamer-do.json"
    if (-not (Test-Path $f)) {
        Info 'Замера «было» ещё нет. Сделаю его сейчас — потом ускорь ПК, перезагрузи и открой этот пункт снова.'
        Measure-PC | ConvertTo-Json | Set-Content -Path $f -Encoding UTF8
        Good 'замер «было» сохранён'; Pause-Key; return
    }
    $do = Get-Content $f -Raw | ConvertFrom-Json
    Unregister-ScheduledTask -TaskName 'MasterKitZamer' -Confirm:$false -ErrorAction SilentlyContinue
    if ($Zamer) { After-Check $do }
    # Windows пишет время загрузки через 1-3 минуты после включения — подождём
    $since = [datetime]$do.when
    for ($t = 0; $t -lt 18; $t++) {
        $ev = $null; try { $ev = Get-WinEvent -FilterHashtable @{ LogName = 'Microsoft-Windows-Diagnostics-Performance/Operational'; Id = 100; StartTime = $since } -MaxEvents 1 -ErrorAction Stop } catch {}
        if ($ev) { break }
        if ($t -eq 0) { Info 'Жду, пока Windows запишет время загрузки (до 3 минут)...' }
        Start-Sleep -Seconds 10
    }
    $po = Measure-PC
    if (-not $ev) { $po.boot = 0 }
    $rows = @(
        @('Загрузка Windows, сек', $do.boot, $po.boot, $false),
        @('Память видна, ГБ', $do.ramGB, $po.ramGB, $true),
        @('Свободно памяти, ГБ', $do.freeGB, $po.freeGB, $true),
        @('Чтение диска, МБ/с', $do.disk, $po.disk, $true),
        @('Скорость памяти, МБ/с', $do.mem, $po.mem, $true),
        @('Тест процессора, сек', $do.cpu, $po.cpu, $false),
        @('Программ в автозагрузке', $do.start, $po.start, $false),
        @('Запущено процессов', $do.procs, $po.procs, $false)
    )
    $out = New-Object System.Collections.Generic.List[string]
    Write-Host ''
    $hdr = '   {0,-26}{1,10}{2,10}   {3}' -f 'Что', 'Было', 'Стало', 'Итог'
    Write-Host $hdr -ForegroundColor White; $out.Add($hdr)
    foreach ($r in $rows) {
        $a = [double]$r[1]; $b = [double]$r[2]; $hi = $r[3]
        $res = '—'; $col = 'Gray'
        if ($a -gt 0 -and $b -gt 0) {
            if ($hi) { $p = ($b / $a - 1) * 100 } else { $p = ($a / $b - 1) * 100 }
            if ([math]::Abs($p) -lt 3) { $res = 'так же' }
            elseif ($p -gt 0) { $res = ('лучше на {0:N0}%' -f $p); $col = 'Green' }
            else { $res = ('хуже на {0:N0}%' -f (-$p)); $col = 'Yellow' }
        } elseif ($b -eq 0 -and $a -gt 0 -and -not $hi -and $r[0] -match 'автозагрузк') { $res = 'всё лишнее убрано'; $col = 'Green' }
        $sa = "$($r[1])"; if ($a -eq 0 -and $r[0] -match 'сек|МБ') { $sa = '—' }
        $sb = "$($r[2])"; if ($b -eq 0 -and $r[0] -match 'сек|МБ') { $sb = '—' }
        $line = '   {0,-26}{1,10}{2,10}   {3}' -f $r[0], $sa, $sb, $res
        Write-Host $line -ForegroundColor $col; $out.Add($line)
    }
    Write-Host ''
    if (-not $po.boot) { Info 'Время загрузки Windows ещё не записала — открой этот пункт через пару минут (меню → 6).' }
    Info 'Загрузка меряется от начала Windows до рабочего стола. Время самой платы (BIOS) сюда не входит.'
    RepAdd 'Замер: было / стало' $out
    Info 'Добавлено в отчёт мастеру (отправится при выходе).'
    Write-Host ''
    Pause-Key
}

function Check-PC {
    Banner 'Проверка компьютера'
    Say 'Проверяю компьютер (ничего не меняю, только смотрю). 1-2 минуты...'
    $found = New-Object System.Collections.Generic.List[object]
    $fixes = New-Object System.Collections.Generic.List[object]
    function Rep([int]$lvl, [string]$text) { $found.Add([pscustomobject]@{ L = $lvl; T = $text }) }   # 3 критично, 2 важно, 1 совет, 0 ок
    function Fix([string]$id, [string]$text, [bool]$auto) { if (-not ($fixes | Where-Object { $_.Id -eq $id })) { $fixes.Add([pscustomobject]@{ Id = $id; T = $text; Auto = $auto }) } }

    $os = Get-CimInstance Win32_OperatingSystem
    $cs = Get-CimInstance Win32_ComputerSystem
    $cpu = Get-CimInstance Win32_Processor | Select-Object -First 1
    $laptop = [bool](Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue)
    Info "Windows: $($os.Caption) $($os.Version)"
    Info "Процессор: $($cpu.Name.Trim())"

    # Память
    $ram = [math]::Round($cs.TotalPhysicalMemory / 1GB, 1)
    $inst = [math]::Round((Get-CimInstance Win32_PhysicalMemory -ErrorAction SilentlyContinue | Measure-Object Capacity -Sum).Sum / 1GB, 1)
    if (-not $inst) { $inst = $ram }
    $used = [math]::Round(100 - $os.FreePhysicalMemory * 100 / $os.TotalVisibleMemorySize)
    Info "Память: установлено $inst ГБ, Windows видит $ram ГБ"
    $bcd = (bcdedit /enum '{current}' 2>$null) -join "`n"
    $limit = $bcd -match '(?im)^\s*(truncatememory|removememory|numproc)\s'
    if ($limit) { Rep 3 'Стоит лимит в настройках загрузки (msconfig → Загрузка → Дополнительные параметры: «Максимум памяти» или «Число процессоров»). Windows из-за этого видит не всю память или не все ядра.'; Fix 'ramlimit' 'Снять лимит памяти и процессоров (после перезагрузки)' $true }
    if ($inst - $ram -gt 0.7) {
        if ($os.OSArchitecture -match '32') { Rep 3 "Windows 32-битная, поэтому видит только $ram ГБ из $inst ГБ. Чтобы работала вся память, нужна 64-битная Windows (переустановка с флешки)." }
        elseif (-not $limit) { Rep 2 "Windows видит $ram ГБ из $inst ГБ. Остальное забрала встроенная видеокарта или планка плохо стоит. Выключи ПК из розетки, вытащи планки, протри контакты ластиком, вставь обратно." }
    }
    Rep 1 'Если на самом деле стоит больше памяти, чем «установлено» выше, — ПК не видит какую-то планку: переставь её в другой слот и протри контакты ластиком.'
    if ($ram -lt 6) { Rep 3 "Windows видит всего $ram ГБ памяти — для Windows 10/11 очень мало. Лучшее ускорение: докупить память (смотри «Апгрейд» ниже)." }
    elseif ($ram -lt 8) { Rep 2 "Памяти $ram ГБ — маловато. Совет: докупить до 16 ГБ." }
    else { Rep 0 "Память: $ram ГБ" }
    if ($used -gt 85) { Rep 2 "Память сейчас занята на $used%. Что-то её ест (смотри список программ ниже)." }

    # Диски
    $sysHDDc = $false
    $sysNum = (Get-Partition -DriveLetter $env:SystemDrive[0] -ErrorAction SilentlyContinue).DiskNumber
    foreach ($d in Get-PhysicalDisk -ErrorAction SilentlyContinue) {
        $isSys = ("$($d.DeviceId)" -eq "$sysNum")
        $nm = "Диск «$($d.FriendlyName)» ($($d.MediaType), {0:N0} ГБ)" -f ($d.Size / 1GB)
        $rc = $d | Get-StorageReliabilityCounter -ErrorAction SilentlyContinue
        if ($d.HealthStatus -ne 'Healthy') { Rep 3 "$nm — здоровье: $($d.HealthStatus). Диск может скоро умереть! Срочно сохрани данные и замени диск." }
        elseif ($rc -and $rc.Wear -ge 80) { Rep 3 "$nm — изношен на $($rc.Wear)%. Пора менять." }
        elseif ($rc -and $rc.ReadErrorsUncorrected -gt 0) { Rep 3 "$nm — есть ошибки чтения ($($rc.ReadErrorsUncorrected)). Сохрани данные, проверь диск (Victoria в Hiren's)." }
        else { $w = ''; if ($rc -and $rc.Wear) { $w = ", износ $($rc.Wear)%" }; Rep 0 "$nm — исправен$w" }
        if ($rc -and $rc.Temperature -ge 60) { Rep 2 "$nm — горячий: $($rc.Temperature)°C." }
        if ($isSys -and $d.MediaType -eq 'HDD') { $sysHDDc = $true }
        if ($isSys -and $d.MediaType -eq 'HDD') { Rep 3 'Windows стоит на обычном жёстком диске (HDD). Это главная причина тормозов. Лучшее ускорение: поставить SSD и перенести Windows (меню «Диски» → 4).'; Fix 'optimize' 'Дефрагментировать диски' $true }
    }
    $sv = Get-Volume -DriveLetter $env:SystemDrive[0]
    $freeGB = [math]::Round($sv.SizeRemaining / 1GB, 1); $freePct = [math]::Round($sv.SizeRemaining * 100 / $sv.Size)
    if ($freeGB -lt 10 -or $freePct -lt 10) { Rep 3 "На диске $($env:SystemDrive) свободно всего $freeGB ГБ ($freePct%). Windows тормозит и может не обновиться."; Fix 'clean' 'Почистить мусор и старые обновления' $true; Fix 'move' 'Перенести игры/программы на другой диск (меню «Диски»)' $false }
    elseif ($freePct -lt 20) { Rep 2 "На диске $($env:SystemDrive) свободно $freeGB ГБ ($freePct%) — лучше освободить."; Fix 'clean' 'Почистить мусор и старые обновления' $true }
    else { Rep 0 "Свободно на $($env:SystemDrive): $freeGB ГБ" }

    # Подкачка
    if (-not $cs.AutomaticManagedPagefile -and -not (Get-CimInstance Win32_PageFileSetting -ErrorAction SilentlyContinue)) {
        Rep 2 'Файл подкачки выключен — из-за этого бывают вылеты игр и программ.'; Fix 'pagefile' 'Включить файл подкачки (автоматически)' $true
    }

    # Автозагрузка
    $start = @(Get-CimInstance Win32_StartupCommand -ErrorAction SilentlyContinue)
    if ($start.Count -gt 10) { Rep 2 "В автозагрузке $($start.Count) программ — Windows долго включается."; }
    else { Rep 0 "Автозагрузка: $($start.Count) программ" }

    # Что грузит процессор
    Info 'Смотрю, что грузит процессор (5 секунд)...'
    $c1 = @{}; foreach ($p in Get-Process) { $c1[$p.Id] = $p.TotalProcessorTime.TotalSeconds }
    Start-Sleep -Seconds 5
    $cores = [Environment]::ProcessorCount; $heavy = @()
    foreach ($p in Get-Process) {
        if ($p.Id -eq 0 -or $p.ProcessName -eq 'Idle' -or -not $c1.ContainsKey($p.Id)) { continue }
        $pct = [math]::Round(($p.TotalProcessorTime.TotalSeconds - $c1[$p.Id]) * 100 / (5 * $cores))
        if ($pct -ge 15) { $heavy += "$($p.ProcessName) ($pct%)" }
    }
    if ($heavy.Count) { Rep 2 ('Сильно грузят процессор: ' + ($heavy -join ', ') + '. Если это не нужная программа — проверь на вирусы/майнеры.') }
    $mem = Get-Process | Sort-Object WorkingSet64 -Descending | Select-Object -First 3 | ForEach-Object { "{0} ({1:N0} МБ)" -f $_.ProcessName, ($_.WorkingSet64 / 1MB) }
    Rep 1 ('Больше всего памяти едят: ' + ($mem -join ', '))

    # Драйверы
    $bad = @(Get-CimInstance Win32_PnPEntity -ErrorAction SilentlyContinue | Where-Object { $_.ConfigManagerErrorCode -ne 0 })
    if ($bad.Count) { Rep 2 ("Устройств без драйвера или с ошибкой: $($bad.Count) (" + (($bad | Select-Object -First 3 | ForEach-Object { $_.Name }) -join '; ') + ')'); Fix 'drivers' 'Поставить недостающие драйверы (сам, с флешки)' $true }
    else { Rep 0 'Драйверы: все устройства работают' }

    # Обновления
    $wu = Get-Service wuauserv -ErrorAction SilentlyContinue
    if ($wu -and $wu.StartType -eq 'Disabled') { Rep 2 'Служба обновлений Windows выключена (кто-то отключил).'; Fix 'wuauserv' 'Включить службу обновлений обратно' $true }
    $last = Get-HotFix -ErrorAction SilentlyContinue | Where-Object { $_.InstalledOn } | Sort-Object InstalledOn -Descending | Select-Object -First 1
    if ($last -and $last.InstalledOn -lt (Get-Date).AddDays(-60)) { Rep 2 ("Обновления не ставились с {0:dd.MM.yyyy}." -f $last.InstalledOn); Fix 'update' 'Запустить обновления Windows (сам, в фоне)' $true }
    elseif ($last) { Rep 0 ("Последнее обновление: {0:dd.MM.yyyy}" -f $last.InstalledOn) }

    # Системные файлы (быстрая проверка)
    Info 'Быстрая проверка системных файлов...'
    $ch = (Dism.exe /Online /Cleanup-Image /CheckHealth) -join ' '
    if ($ch -match 'repairable|подлежит восстановлению|можна відновити|не подлежит|не можна') { Rep 2 'Системные файлы Windows повреждены.'; Fix 'sysfiles' 'Починить системные файлы (sfc + DISM, 15-30 минут)' $true }
    else { Rep 0 'Системные файлы: повреждений не найдено' }

    # Вылеты и синие экраны за 30 дней
    $since = (Get-Date).AddDays(-30)
    $bsod = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WER-SystemErrorReporting'; Id = 1001; StartTime = $since } -ErrorAction SilentlyContinue).Count
    $off = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; Id = 41; StartTime = $since } -ErrorAction SilentlyContinue).Count
    $apps = @(Get-WinEvent -FilterHashtable @{ LogName = 'Application'; ProviderName = 'Application Error'; Id = 1000; StartTime = $since } -ErrorAction SilentlyContinue)
    if ($bsod -gt 0) { Rep 3 "Синих экранов за 30 дней: $bsod. Проверь память (Memtest86+ с флешки), диск и драйверы."; Fix 'drivers' 'Поставить недостающие драйверы (сам, с флешки)' $true }
    if ($off -gt 2) { Rep 2 "Компьютер внезапно выключался $off раз за 30 дней. Причины: блок питания, перегрев, свет, или выключали кнопкой." }
    if ($apps.Count -gt 5) {
        $top = $apps | Group-Object { $_.Properties[0].Value } | Sort-Object Count -Descending | Select-Object -First 3 | ForEach-Object { "$($_.Name) ($($_.Count))" }
        Rep 1 ('Программы вылетали: ' + ($top -join ', '))
    }
    if ($bsod -eq 0 -and $off -le 2) { Rep 0 'Синих экранов и аварийных выключений нет' }

    # Температура (если материнская плата отдаёт)
    $tz = Get-CimInstance -Namespace root/wmi -ClassName MSAcpi_ThermalZoneTemperature -ErrorAction SilentlyContinue
    if ($tz) {
        $t = [math]::Round((($tz | Measure-Object CurrentTemperature -Maximum).Maximum / 10) - 273.15)
        if ($t -ge 85) { Rep 3 "Температура около $t°C — перегрев! Почисти от пыли, замени термопасту." }
        elseif ($t -ge 75) { Rep 2 "Температура около $t°C — горячо. Почисти от пыли." }
        elseif ($t -gt 0) { Rep 0 "Температура около $t°C" }
    } else { Rep 1 'Температуру Windows не показывает. Если ПК шумит или греется — почисти от пыли.' }

    # Защита от вирусов
    $mp = Get-MpComputerStatus -ErrorAction SilentlyContinue
    $av = @(Get-CimInstance -Namespace root/SecurityCenter2 -ClassName AntiVirusProduct -ErrorAction SilentlyContinue | ForEach-Object { $_.displayName })
    if ($mp -and $mp.AntivirusEnabled) {
        $threats = @(Get-MpThreatDetection -ErrorAction SilentlyContinue)
        if ($threats.Count) { Rep 3 "Защитник находил угрозы: $($threats.Count). Открой Безопасность Windows → Журнал защиты." }
        if ($mp.AntivirusSignatureAge -gt 7 -or $mp.QuickScanAge -gt 14) { Rep 2 "Базы антивируса старые ($($mp.AntivirusSignatureAge) дн.) или давно не было проверки."; Fix 'defender' 'Обновить базы и проверить на вирусы' $true }
        else { Rep 0 'Защитник Windows работает' }
    } elseif ($av.Count) { Rep 1 ('Стоит антивирус: ' + ($av -join ', ') + '. Проверь им ПК.') }
    else { Rep 3 'Антивирус не работает!'; Fix 'defender' 'Обновить базы и проверить на вирусы' $true }

    # Питание
    $scheme = (powercfg /getactivescheme) -join ' '
    if ($scheme -match 'a1841308-3541-4fab-bc81-f71556f20b4a') { Rep 2 'Включена схема «Экономия энергии» — процессор работает медленно.'; Fix 'power' 'Включить нормальную схему питания' $true }
    elseif (-not $laptop -and $scheme -match '381b4222-f694-41f0-9685-ff5bb260df2e') { Rep 1 'Схема питания «Сбалансированная». На ПК можно «Высокую производительность».'; Fix 'power' 'Включить схему «Высокая производительность»' $true }

    # Предустановленный мусор
    $light = Join-Path $PSScriptRoot 'Light-Tweaks.ps1'
    $junk = @(Get-AppxPackage -AllUsers -ErrorAction SilentlyContinue | Where-Object { $_.Name -match 'BingNews|BingWeather|Solitaire|CandyCrush|king\.com|Clipchamp|MicrosoftTeams|MSTeams|SkypeApp|ZuneVideo|ZuneMusic|GetHelp|Getstarted|Spotify|Disney|TikTok' })
    if ($junk.Count -ge 3 -and (Test-Path $light)) { Rep 1 "Лишних предустановленных приложений и рекламы: $($junk.Count)."; Fix 'light' 'Убрать рекламу и лишние приложения (Магазин, Защитник, обновления остаются)' $true }

    # Скорость включения
    $bootS = 0; $postS = 0
    try {
        $ev = Get-WinEvent -FilterHashtable @{ LogName = 'Microsoft-Windows-Diagnostics-Performance/Operational'; Id = 100 } -MaxEvents 1 -ErrorAction Stop
        $bd = (([xml]$ev.ToXml()).Event.EventData.Data | Where-Object { $_.Name -eq 'BootDuration' }).'#text'
        if ($bd) { $bootS = [math]::Round([int64]$bd / 1000) }
    } catch {}
    $pwr = Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power' -ErrorAction SilentlyContinue
    if ($pwr -and $pwr.FwPOSTTime) { $postS = [math]::Round([int64]$pwr.FwPOSTTime / 1000) }
    if ($bootS -or $postS) {
        $pt = "$postS сек"; if (-not $postS) { $pt = 'не видно' }
        $bt = "Включение: плата (BIOS) $pt + Windows $bootS сек (по журналу Windows)."
        if ($postS -ge 7) { Rep 2 "$bt Плата думает долго, это можно ускорить в BIOS на 5-10 секунд." }
        else { Rep 1 $bt }
    }
    # Плата: на старых платах (без UEFI) Windows не видит время BIOS, а оно часто 10-15 сек
    if ($postS -ge 7 -or (-not $postS -and -not $laptop)) { Fix 'bios' 'Ускорить саму плату: в конце перезагружу в BIOS и покажу, что переключить' $true }
    # SSD в режиме IDE — медленнее и дольше грузится. Готовим Windows к AHCI, чтобы после переключения в BIOS не было синего экрана.
    $script:ahciPrep = $false; $script:ahciOffer = $false
    $hdc = @(Get-CimInstance Win32_IDEController -ErrorAction SilentlyContinue | ForEach-Object { $_.Name })
    if (($hdc | Where-Object { $_ -match 'IDE|ATA' -and $_ -notmatch 'AHCI|RAID|NVM' }) -and -not ($hdc | Where-Object { $_ -match 'AHCI' })) {
        Rep 2 'Диски работают в старом режиме IDE — SSD медленнее, загрузка дольше. Нужен режим AHCI.'
        $script:ahciOffer = $true
    }
    $hibOff = ((Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Power' -ErrorAction SilentlyContinue).HibernateEnabled -eq 0)
    if (-not $pwr -or $pwr.HiberbootEnabled -ne 1 -or $hibOff) { Rep 2 'Быстрый запуск Windows выключен — включение дольше.'; Fix 'faststart' 'Включить быстрый запуск Windows' $true }
    $junkStart = @(Get-JunkStartup)
    if ($junkStart.Count) { Rep 2 ("Лишнее в автозагрузке: {0}." -f (($junkStart | ForEach-Object { $_.name }) -join ', ')); Fix 'startupapps' 'Убрать лишнее из автозагрузки (Steam, Discord, Edge и т.п. работают, просто не стартуют сами)' $true }
    $bm = (bcdedit /enum '{bootmgr}' 2>$null) -join "`n"
    $nLoaders = @((bcdedit /enum osloader 2>$null) | Where-Object { $_ -match '^identifier|^идентификатор|^Ідентифікатор' }).Count
    if ($bm -match '(?im)^\s*timeout\s+(\d+)' -and [int]$Matches[1] -gt 3 -and $nLoaders -gt 1) { $script:bmOld = [int]$Matches[1]; Rep 1 "При включении меню выбора системы ждёт $($script:bmOld) сек."; Fix 'bootmenu' 'Сократить ожидание меню выбора системы до 3 секунд' $true }

    # Слабый ПК
    if ($ram -lt 8 -or $sysHDDc) { Fix 'visual' 'Выключить лишние анимации и эффекты (быстрее на слабом ПК)' $true }
    Fix 'clean' 'Почистить мусор и временные файлы' $true

    # Перезагрузка
    $up = (Get-Date) - $os.LastBootUpTime
    if ($up.TotalDays -gt 7) { Rep 1 ("Компьютер не перезагружался {0:N0} дней. Перезагрузка часто помогает." -f $up.TotalDays) }

    # ---- Отчёт ----
    $names = @{ 3 = 'КРИТИЧНО'; 2 = 'ВАЖНО'; 1 = 'СОВЕТ'; 0 = 'OK' }
    $colors = @{ 3 = 'Red'; 2 = 'Yellow'; 1 = 'Cyan'; 0 = 'Green' }
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add("ПРОВЕРКА ПК $(Get-Date -Format 'dd.MM.yyyy HH:mm')  ($env:COMPUTERNAME)")
    Write-Host ''; Write-Host '========== РЕЗУЛЬТАТ ==========' -ForegroundColor White
    foreach ($r in ($found | Sort-Object L -Descending)) {
        Write-Host ("[{0}] {1}" -f $names[$r.L], $r.T) -ForegroundColor $colors[$r.L]
        $lines.Add(("[{0}] {1}" -f $names[$r.L], $r.T))
    }
    RepAdd 'Проверка ПК' @($lines | Select-Object -Skip 1)
    Upgrade-PC -Short

    Write-Host ''; Write-Host '========== УСКОРЕНИЕ ==========' -ForegroundColor White
    Info 'Что сделаю:'
    foreach ($f in ($fixes | Where-Object { $_.Id -ne 'light' })) { $note = ''; if ($f.Id -eq 'sysfiles') { $note = ' (15-30 минут)' }; Info ("  - {0}{1}" -f $f.T, $note) }
    Write-Host ''
    Write-Host '   Enter — УСКОРИТЬ' -ForegroundColor Green
    Write-Host '   0 — выйти, ничего не меняя'
    Write-Host '   м — другое (диски, перенос, убрать рекламу, откат)' -ForegroundColor DarkGray
    $ans = (Read-Host 'Выбор').Trim()
    if ($ans -eq '0') { Finish-Run; exit }
    if ($ans -imatch '^(м|m|v)$') { return }
    $sel = @()
    if (-not $ans -or $ans -imatch '^(все|всі|all|д|да)$') { $sel = @($fixes | Where-Object { $_.Id -ne 'light' }) } else { foreach ($n in ($ans -split '[,\s]+' | Where-Object { $_ -match '^\d+$' })) { if ([int]$n -ge 1 -and [int]$n -le $fixes.Count) { $sel += $fixes[[int]$n - 1] } } }
    if (-not $sel.Count) { return }
    if ((Make-RestorePoint) -eq $false) { return }
    Ensure-Recovery | Out-Null
    Save-ZamerDo
    foreach ($f in $sel) {
        Say $f.T
        switch ($f.Id) {
            'clean' {
                foreach ($t in @($env:TEMP, "$env:SystemRoot\Temp")) { Get-ChildItem -LiteralPath $t -Recurse -Force -File -ErrorAction SilentlyContinue | Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-1) } | Remove-Item -Force -ErrorAction SilentlyContinue }
                Dism.exe /Online /Cleanup-Image /StartComponentCleanup | Out-Null
                Good ("готово, свободно на {0}: {1:N1} ГБ" -f $env:SystemDrive, ((Get-Volume -DriveLetter $env:SystemDrive[0]).SizeRemaining / 1GB))
            }
            'sysfiles' { Dism.exe /Online /Cleanup-Image /RestoreHealth; sfc.exe /scannow; Good 'проверка закончена' }
            'defender' { Update-MpSignature -ErrorAction SilentlyContinue; Start-MpScan -ScanType QuickScan -ErrorAction SilentlyContinue; $th = @(Get-MpThreatDetection -ErrorAction SilentlyContinue); if ($th.Count) { Bad "Найдено угроз: $($th.Count) — открой Безопасность Windows → Журнал защиты" } else { Good 'угроз не найдено' } }
            'power' {
                if ((powercfg /getactivescheme) -join ' ' -match '([0-9a-fA-F-]{36})') { Add-Undo ([pscustomobject]@{ type = 'power'; old = $Matches[1]; when = (Get-Date).ToString('s') }) }
                if ($laptop) { powercfg /setactive SCHEME_BALANCED } else { powercfg /setactive SCHEME_MIN }
                Good 'схема питания изменена'
            }
            'pagefile' {
                Add-Undo ([pscustomobject]@{ type = 'pagefile'; old = [bool]$cs.AutomaticManagedPagefile; when = (Get-Date).ToString('s') })
                Set-CimInstance -InputObject (Get-CimInstance Win32_ComputerSystem) -Property @{ AutomaticManagedPagefile = $true } -ErrorAction SilentlyContinue
                Good 'файл подкачки включён (заработает после перезагрузки)'
            }
            'wuauserv' { Add-Undo ([pscustomobject]@{ type = 'service'; name = 'wuauserv'; old = 'Disabled'; when = (Get-Date).ToString('s') }); Set-Service wuauserv -StartupType Manual; Good 'служба обновлений включена' }
            'optimize' { Get-Volume | Where-Object { $_.DriveLetter -and $_.DriveType -eq 'Fixed' } | ForEach-Object { Info "Диск $($_.DriveLetter):"; Optimize-Volume -DriveLetter $_.DriveLetter -ErrorAction SilentlyContinue }; Good 'диски оптимизированы' }
            'light' { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $light -Auto; Good 'лишнее убрано (вернуть: MASTER → 4_Облегчить_Windows.cmd → 2)' }
            'startup' { Info 'Отключай ненужное. НЕ трогай драйверы звука/видео/тачпада и антивирус.'; Start-Process taskmgr.exe -ArgumentList '/0 /startup'; Read-Host 'Когда закончишь, нажми Enter' | Out-Null }
            'drivers' {
                $sdio = Get-ChildItem (Join-Path $PSScriptRoot 'SDIO') -Filter 'SDIO_x64*.exe' -ErrorAction SilentlyContinue | Select-Object -First 1
                if ($sdio) { Info 'Ставлю недостающие драйверы с флешки, ничего нажимать не надо (5-15 минут)...'; Start-Process $sdio.FullName -WorkingDirectory $sdio.DirectoryName -ArgumentList '-license -expertmode -nostop -autoinstall -autoclose' -Wait; Good 'драйверы поставлены' }
                else { Info 'Драйверов на флешке нет — ищу через Центр обновлений Windows.'; try { Start-Process "$env:SystemRoot\System32\UsoClient.exe" -ArgumentList 'StartScan' -WindowStyle Hidden -ErrorAction Stop } catch {}; Good 'поиск драйверов запущен в фоне' }
            }
            'update' { try { Start-Process "$env:SystemRoot\System32\UsoClient.exe" -ArgumentList 'StartScan' -WindowStyle Hidden -ErrorAction Stop; Good 'обновления ищутся и ставятся в фоне' } catch { Start-Process 'ms-settings:windowsupdate'; Info 'Нажми «Проверить наличие обновлений».' } }
            'bios' { }
            'visual' {
                $vk = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\VisualEffects'
                if (-not (Test-Path $vk)) { New-Item -Path $vk -Force | Out-Null }
                $oldv = (Get-ItemProperty $vk -ErrorAction SilentlyContinue).VisualFXSetting; if ($null -eq $oldv) { $oldv = 0 }
                Add-Undo ([pscustomobject]@{ type = 'visual'; old = [int]$oldv; when = (Get-Date).ToString('s') })
                Set-ItemProperty $vk -Name VisualFXSetting -Value 2 -Type DWord
                Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name FontSmoothing -Value '2'
                Good 'эффекты выключены, шрифты остались гладкими (полностью — после перезагрузки)'
            }
            'ramlimit' {
                $vals = @{}
                foreach ($k in 'truncatememory', 'removememory', 'numproc') { if ($bcd -match "(?im)^\s*$k\s+(\S+)") { $vals[$k] = $Matches[1] } }
                Add-Undo ([pscustomobject]@{ type = 'bcd'; old = ($vals.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ';'; when = (Get-Date).ToString('s') })
                foreach ($k in $vals.Keys) { bcdedit /deletevalue '{current}' $k | Out-Null }
                Good 'лимит снят — после перезагрузки Windows увидит всю память и все ядра'
            }
            'move' { Info 'Это делается в главном меню: пункт 3 «Диски» → перенос. Меню откроется дальше.' }
            'faststart' {
                $pk = 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power'
                $oldHb = (Get-ItemProperty $pk -ErrorAction SilentlyContinue).HiberbootEnabled; if ($null -eq $oldHb) { $oldHb = -1 }
                $oldHib = ((Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Power' -ErrorAction SilentlyContinue).HibernateEnabled -ne 0)
                $sk = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Serialize'
                $oldDelay = $null; try { $oldDelay = (Get-ItemProperty $sk -Name StartupDelayInMSec -ErrorAction Stop).StartupDelayInMSec } catch {}
                Add-Undo ([pscustomobject]@{ type = 'faststart'; hb = [int]$oldHb; hib = [bool]$oldHib; delay = $oldDelay; when = (Get-Date).ToString('s') })
                powercfg /hibernate on 2>$null | Out-Null
                Set-ItemProperty $pk -Name HiberbootEnabled -Value 1 -Type DWord
                if (-not (Test-Path $sk)) { New-Item -Path $sk -Force | Out-Null }
                Set-ItemProperty $sk -Name StartupDelayInMSec -Value 0 -Type DWord
                Good 'быстрый запуск включён (работает, когда ПК выключают через «Завершение работы»)'
            }
            'startupapps' {
                $items = @(Get-JunkStartup)
                Add-Undo ([pscustomobject]@{ type = 'startupapp'; items = $items; when = (Get-Date).ToString('s') })
                foreach ($it in $items) {
                    if (-not (Test-Path $it.key)) { New-Item -Path $it.key -Force | Out-Null }
                    Set-ItemProperty $it.key -Name $it.name -Value ([byte[]](3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)) -Type Binary
                    Info "  выключен автозапуск: $($it.name)"
                }
                Good 'автозагрузка почищена (вернуть: главное меню → 5)'
            }
            'bootmenu' {
                Add-Undo ([pscustomobject]@{ type = 'bcdtimeout'; old = $script:bmOld; when = (Get-Date).ToString('s') })
                bcdedit /timeout 3 | Out-Null
                Good 'меню выбора системы теперь ждёт 3 секунды'
            }
        }
    }
    Write-Host ''; Good 'ГОТОВО.'
    Info 'Если что-то не так: главное меню → 5 «Вернуть как было», или точка восстановления.'
    if ($script:ahciOffer) {
        Write-Host ''
        Write-Host '   ОТДЕЛЬНО (по желанию): режим дисков AHCI — самое сильное ускорение загрузки и SSD.' -ForegroundColor White
        Info 'Сейчас диски в старом режиме IDE. Я только подготовлю Windows, в BIOS переключишь сам.'
        Info 'Если после переключения синий экран — в BIOS верни SATA Mode на IDE, всё будет как было.'
        if (Ask '   Подготовить Windows к AHCI?') {
            $sk = 'HKLM:\SYSTEM\CurrentControlSet\Services\storahci'
            if (Test-Path $sk) {
                $oldSt = (Get-ItemProperty $sk -ErrorAction SilentlyContinue).Start
                Add-Undo ([pscustomobject]@{ type = 'ahci'; old = [int]$oldSt; when = (Get-Date).ToString('s') })
                Set-ItemProperty $sk -Name Start -Value 0 -Type DWord
                Remove-Item "$sk\StartOverride" -Recurse -Force -ErrorAction SilentlyContinue
                $script:ahciPrep = $true
                if (-not ($sel | Where-Object { $_.Id -eq 'bios' })) { $sel += [pscustomobject]@{ Id = 'bios'; T = ''; Auto = $true } }
                Good 'Windows готова к AHCI. Пока в BIOS режим IDE — всё работает как раньше.'
            } else { Info 'драйвера AHCI нет в этой Windows — режим IDE не трогаю' }
        }
    }
    # Замер «после» сам запустится после перезагрузки (только смотрит, ничего не меняет)
    if (Test-Path "$kitDir\zamer-do.json") {
        if (Register-AfterCheck) { Info 'После перезагрузки программа сама откроется: проверит, что всё цело, починит если надо, и покажет «было / стало».' }
    }
    if ($sel | Where-Object { $_.Id -eq 'bios' }) {
        Write-Host ''
        Write-Host '   В BIOS переключи (стрелками, Enter — выбрать):' -ForegroundColor White
        Write-Host '     1. Fast Boot (Быстрая загрузка) → Enabled' -ForegroundColor Yellow
        Write-Host '     2. Boot Option #1 (первый диск) → твой SSD, остальные Boot Option → Disabled' -ForegroundColor Yellow
        Write-Host '     3. Network / PXE / LAN Boot → Disabled' -ForegroundColor Yellow
        if ($script:ahciPrep) { Write-Host '     4. Storage Configuration → SATA Mode → AHCI   (самое важное)' -ForegroundColor Yellow }
        Write-Host '     Потом F10 → Yes (сохранить и выйти).' -ForegroundColor Yellow
        if ($script:ahciPrep) { Write-Host '   Если вдруг синий экран — верни SATA Mode обратно на IDE, всё запустится как было.' -ForegroundColor DarkGray }
        Write-Host '   Старый жёсткий диск, если он не нужен, лучше отключить кабелем — плата ждёт его 2-5 сек.' -ForegroundColor DarkGray
        Write-Host '   Сменить это изнутри Windows программа не может — только сама плата.' -ForegroundColor DarkGray
        $uefi = ($env:firmware_type -eq 'UEFI')
        if (-not $uefi) { Write-Host '   Сразу после перезагрузки жми Del (или F2), чтобы попасть в BIOS.' -ForegroundColor White }
        Write-Host ''
        $a = Read-Host '  Enter — перезагрузить в BIOS сейчас, 0 — потом'
        if ($a.Trim() -ne '0') {
            Finish-Run
            if ($uefi) { shutdown.exe /r /fw /t 3 2>$null; if ($LASTEXITCODE -ne 0) { shutdown.exe /r /t 3 } } else { shutdown.exe /r /t 3 }
            exit
        }
    }
    Write-Host ''
    $a = Read-Host '  Enter — перезагрузить компьютер сейчас, м — другие функции, 0 — выйти'
    if ($a -match '^(м|m|v)$') { return }
    Finish-Run
    if ($a.Trim() -ne '0') { shutdown.exe /r /t 3 }
    exit
}


# ========================= АПГРЕЙД =========================
function Get-Prices {
    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
        $r = Invoke-WebRequest -UseBasicParsing -TimeoutSec 8 -Uri "https://raw.githubusercontent.com/Yompix/yompix.github.io/master-usb/prices.json?t=$([DateTime]::Now.Ticks)" -ErrorAction Stop
        $txt = [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray())
        $j = $txt | ConvertFrom-Json
        try { [IO.File]::WriteAllText((Join-Path (Split-Path $PSScriptRoot -Parent) 'prices.json'), $txt, (New-Object Text.UTF8Encoding($false))) } catch {}
        $j | Add-Member -NotePropertyName local -NotePropertyValue $false -Force
        return $j
    } catch {}
    foreach ($f in @((Join-Path (Split-Path $PSScriptRoot -Parent) 'prices.json'), (Join-Path $PSScriptRoot 'prices.json'))) {
        if (Test-Path $f) { try { $j = [IO.File]::ReadAllText($f, [Text.Encoding]::UTF8) | ConvertFrom-Json; $j | Add-Member -NotePropertyName local -NotePropertyValue $true -Force; return $j } catch {} }
    }
    return $null
}
# ========================= ЧТО ВНУТРИ ПК (вместо CPU-Z, AIDA и т.п.) =========================
function Hardware-Info {
    Banner 'Что внутри ПК'
    Info 'Собираю данные из самой Windows, ничего не скачиваю и ничего не меняю...'
    $out = New-Object System.Collections.Generic.List[string]
    function Head([string]$t) { Section $t; $out.Add(''); $out.Add("== $t ==") }
    function Row([string]$l, [string]$v, [string]$c = 'White') {
        $dots = [math]::Max(2, 22 - $l.Length)
        Write-Host ('     ' + $l + ' ') -ForegroundColor Gray -NoNewline; Write-Host ([string][char]0x00B7 * $dots) -ForegroundColor DarkGray -NoNewline; Write-Host (' ' + $v) -ForegroundColor $c
        $out.Add(('{0}: {1}' -f $l, $v))
    }
    function Note([string]$t, [string]$c = 'Cyan') { Write-Host ('       ' + [char]0x25BA + ' ' + $t) -ForegroundColor $c; $out.Add('  > ' + $t) }
    function Q($cls, $ns = 'root\cimv2') { try { @(Get-CimInstance -ClassName $cls -Namespace $ns -ErrorAction Stop) } catch { @() } }

    $cs = Q Win32_ComputerSystem | Select-Object -First 1
    $os = Q Win32_OperatingSystem | Select-Object -First 1
    $cpu = Q Win32_Processor | Select-Object -First 1
    $mb = Q Win32_BaseBoard | Select-Object -First 1
    $bios = Q Win32_BIOS | Select-Object -First 1
    $ch = @((Q Win32_SystemEnclosure | Select-Object -First 1).ChassisTypes)
    $bat = Q Win32_Battery
    $laptop = [bool](($ch | Where-Object { $_ -in 8, 9, 10, 11, 12, 14, 18, 21, 30, 31, 32 }) -or $bat.Count)

    # ---- Windows ----
    Head 'Windows'
    $cv = Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion' -ErrorAction SilentlyContinue
    $ver = "$($cv.DisplayVersion)"; if (-not $ver) { $ver = "$($cv.ReleaseId)" }
    $bits = "$($os.OSArchitecture)" -replace '64-разрядная|64-bit', '64 бит' -replace '32-разрядная|32-bit', '32 бит'
    Row 'Система' ('{0} {1} (сборка {2}.{3}), {4}' -f ($os.Caption -replace 'Microsoft |Майкрософт ', ''), $ver, $cv.CurrentBuildNumber, $cv.UBR, $bits)
    $lic = $null; try { $lic = Get-CimInstance SoftwareLicensingProduct -Filter "ApplicationID='55c92734-d682-4d71-983e-d6ec3f16059f' AND PartialProductKey IS NOT NULL" -ErrorAction Stop | Select-Object -First 1 } catch {}
    if ($lic) { if ($lic.LicenseStatus -eq 1) { Row 'Активация' 'активирована' 'Green' } else { Row 'Активация' 'НЕ активирована — нужен ключ клиента' 'Yellow' } } else { Row 'Активация' 'не определилась' 'DarkGray' }
    if ($os.InstallDate) { Row 'Установлена' $os.InstallDate.ToString('dd.MM.yyyy') }
    if ($os.LastBootUpTime) { $up = (Get-Date) - $os.LastBootUpTime; Row 'Работает без перезагрузки' ('{0} дн {1} ч' -f [int][math]::Floor($up.TotalDays), $up.Hours) $(if ($up.TotalDays -gt 7) { 'Yellow' } else { 'White' }) }
    $fw = (Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control' -ErrorAction SilentlyContinue).PEFirmwareType
    $sb = $null; try { $sb = Confirm-SecureBootUEFI -ErrorAction Stop } catch {}
    $mode = 'не определился'; if ($fw -eq 2) { $mode = 'UEFI' + $(if ($sb) { ', Secure Boot включён' } elseif ($sb -eq $false) { ', Secure Boot выключен' } else { '' }) } elseif ($fw -eq 1) { $mode = 'Legacy BIOS (старый режим, MBR)' }
    Row 'Режим загрузки' $mode

    # ---- Плата ----
    Head 'Материнская плата'
    Row 'Компьютер' ('{0} {1} ({2})' -f "$($cs.Manufacturer)".Trim(), "$($cs.Model)".Trim(), $(if ($laptop) { 'ноутбук' } else { 'настольный' }))
    Row 'Плата' ('{0} {1}' -f "$($mb.Manufacturer)".Trim(), "$($mb.Product)".Trim())
    $bd = ''; if ($bios.ReleaseDate) { $bd = $bios.ReleaseDate.ToString('dd.MM.yyyy') }
    Row 'BIOS' ('{0} от {1}' -f "$($bios.SMBIOSBIOSVersion)".Trim(), $bd)
    $slotsSys = Q Win32_SystemSlot
    $pcie = @($slotsSys | Where-Object { "$($_.SlotDesignation)" -match 'PCI|PCIE|PEG|x16|x1' })
    if ($pcie.Count) {
        foreach ($sl in $pcie) { $st = switch ([int]$sl.CurrentUsage) { 3 { 'свободен' } 4 { 'занят' } default { '?' } }; Row ('  ' + "$($sl.SlotDesignation)".Trim()) $st $(if ($st -eq 'свободен') { 'Green' } else { 'White' }) }
    }

    # ---- Процессор ----
    Head 'Процессор'
    Row 'Модель' "$($cpu.Name)".Trim()
    Row 'Ядра / потоки' ('{0} / {1}, до {2} МГц' -f $cpu.NumberOfCores, $cpu.NumberOfLogicalProcessors, $cpu.MaxClockSpeed)
    $sock = "$($cpu.SocketDesignation)".Trim()
    if ($sock -notmatch 'AM\d|FM\d|LGA|BGA|PGA|TR\d|sTR|STRX') { if ($cpu.Name -match 'FX-|Phenom|Athlon II|Athlon\(tm\) II|Sempron') { $sock = 'AM3/AM3+ (по модели процессора)' } elseif ($cpu.Name -match 'Ryzen') { $sock = 'AM4/AM5 (по модели процессора)' } else { $sock = 'не определился' } }
    Row 'Сокет' $sock
    Row 'Загрузка сейчас' ("$($cpu.LoadPercentage) %")
    if ($null -ne $cpu.VirtualizationFirmwareEnabled) { Row 'Виртуализация' $(if ($cpu.VirtualizationFirmwareEnabled) { 'включена' } else { 'выключена в BIOS' }) }
    $tz = Q MSAcpi_ThermalZoneTemperature 'root\wmi'
    if ($tz.Count) { $t = [math]::Round(($tz | Measure-Object CurrentTemperature -Maximum).Maximum / 10 - 273.15); if ($t -gt 0 -and $t -lt 120) { Row 'Температура (датчик платы)' "$t °C" $(if ($t -ge 80) { 'Red' } elseif ($t -ge 65) { 'Yellow' } else { 'Green' }) } }

    # ---- Память ----
    Head 'Оперативная память'
    $sticks = Q Win32_PhysicalMemory
    $arr = Q Win32_PhysicalMemoryArray | Where-Object { $_.Use -eq 3 } | Select-Object -First 1
    $slots = 0; if ($arr) { $slots = [int]$arr.MemoryDevices }
    $maxGB = 0; if ($arr -and $arr.MaxCapacityEx) { $maxGB = [math]::Round($arr.MaxCapacityEx / 1MB) } elseif ($arr -and $arr.MaxCapacity) { $maxGB = [math]::Round($arr.MaxCapacity / 1MB) }
    $types = @{ 17 = 'SDRAM'; 18 = 'DDR'; 19 = 'RDRAM'; 20 = 'DDR'; 21 = 'DDR2'; 22 = 'DDR2'; 24 = 'DDR3'; 26 = 'DDR4'; 27 = 'LPDDR'; 28 = 'LPDDR2'; 29 = 'LPDDR3'; 30 = 'LPDDR4'; 34 = 'DDR5'; 35 = 'LPDDR5' }
    $ff = @{ 8 = 'DIMM (для ПК)'; 12 = 'SO-DIMM (для ноутбука)' }
    $inst = [math]::Round(($sticks | Measure-Object Capacity -Sum).Sum / 1GB, 1)
    $seen = [math]::Round($cs.TotalPhysicalMemory / 1GB, 1)
    $type = ''; $form = ''
    foreach ($m in $sticks) { if (-not $type) { $type = $types[[int]$m.SMBIOSMemoryType] }; if (-not $type) { $type = $types[[int]$m.MemoryType] }; if (-not $form) { $form = $ff[[int]$m.FormFactor] } }
    if (-not $type) {
        $pn = ($sticks | ForEach-Object { "$($_.PartNumber) $($_.Speed)" }) -join ' '
        if ($pn -match 'DDR5|PC5') { $type = 'DDR5' } elseif ($pn -match 'DDR4|PC4|2133|2400|2666|2933|3200') { $type = 'DDR4' } elseif ($pn -match 'DDR3|PC3|1066|1333|1600|1866') { $type = 'DDR3' } elseif ($pn -match 'DDR2|PC2|667|800') { $type = 'DDR2' } elseif ($cpu.Name -match 'FX-|Phenom II|Athlon II') { $type = 'DDR3' }
        if ($type) { $type += ' (определил по планкам)' }
    }
    if (-not $type) { $type = 'не определился — смотри наклейку на планке' }
    Row 'Всего стоит' ('{0} ГБ, тип {1}, {2}' -f $inst, $type, $form)
    if ($inst -gt 0 -and $seen -lt $inst - 0.8) {
        Row 'Windows видит' ("$seen ГБ") 'Red'
        if ("$($os.OSArchitecture)" -match '32') { Note 'Windows 32-битная — она больше ~3.5 ГБ не видит. Нужна 64-битная Windows.' 'Yellow' }
        else { Note 'Часть памяти не работает: выключи ПК, вынь планки, протри контакты ластиком, поменяй их местами по слотам. Если не помогло — одна планка или слот неисправны.' 'Yellow' }
    } else { Row 'Windows видит' ("$seen ГБ") 'Green' }
    $i = 0
    foreach ($m in $sticks) {
        $i++
        $sp = $m.ConfiguredClockSpeed; if (-not $sp) { $sp = $m.Speed }
        if ("$type" -like 'DDR3*' -and $sp -gt 0 -and $sp -lt 800) { $sp = $sp * 2 }
        Row ('  планка ' + $i) ('{0} ГБ, {1} МГц, слот {2}, {3} {4}' -f [math]::Round($m.Capacity / 1GB, 1), $sp, "$($m.DeviceLocator)".Trim(), "$($m.Manufacturer)".Trim(), "$($m.PartNumber)".Trim())
    }
    if ($slots) {
        $freeS = [math]::Max(0, $slots - $sticks.Count)
        Row 'Слоты' ('всего {0}, свободно {1}' -f $slots, $freeS) $(if ($freeS) { 'Green' } else { 'White' })
    }
    if ($maxGB -gt 0) { Row 'Максимум для платы' "$maxGB ГБ (по данным BIOS)" }
    $base = ("$type" -split ' ')[0]
    if ($base -match '^DDR\d$') {
        $all = @('DDR2', 'DDR3', 'DDR4', 'DDR5') | Where-Object { $_ -ne $base }
        Note ('Подходит только {0} {1}. {2} сюда НЕ встанут — другой разъём.' -f $base, $(if ($form) { ($form -split ' ')[0] } else { '' }), ($all -join ', ')) 'Cyan'
        if ($base -eq 'DDR3') { Note 'Для старых плат бери обычную DDR3 1.5 V, не DDR3L-только (1.35 V) — некоторые старые платы с ней не стартуют.' 'DarkGray' }
    }

    # ---- Видео и монитор ----
    Head 'Видеокарта и монитор'
    $vram = @{}
    Get-ChildItem 'HKLM:\SYSTEM\ControlSet001\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}' -ErrorAction SilentlyContinue | ForEach-Object {
        $pp = Get-ItemProperty $_.PSPath -ErrorAction SilentlyContinue
        if ($pp.DriverDesc -and $pp.'HardwareInformation.qwMemorySize') { $vram[$pp.DriverDesc] = [math]::Round([int64]$pp.'HardwareInformation.qwMemorySize' / 1GB, 1) }
    }
    foreach ($g in Q Win32_VideoController) {
        $gb = $vram[$g.Name]; if (-not $gb -and $g.AdapterRAM) { $gb = [math]::Round($g.AdapterRAM / 1GB, 1) }
        Row 'Видеокарта' ('{0}, {1} ГБ' -f "$($g.Name)".Trim(), $gb)
        $dd = ''; if ($g.DriverDate) { $dd = $g.DriverDate.ToString('dd.MM.yyyy') }
        $c = 'White'; if ($g.Name -match 'Basic Display|Стандартный|Базовый') { $c = 'Red' }
        Row '  драйвер' ('{0} от {1}' -f $g.DriverVersion, $dd) $c
        if ($c -eq 'Red') { Note 'Драйвер видеокарты не установлен — поставь его (флешка мастера → драйверы).' 'Yellow' }
        if ($g.CurrentHorizontalResolution) { Row '  экран' ('{0} x {1}, {2} Гц' -f $g.CurrentHorizontalResolution, $g.CurrentVerticalResolution, $g.CurrentRefreshRate) }
    }
    foreach ($mon in Q WmiMonitorID 'root\wmi') {
        $nm = (($mon.UserFriendlyName | Where-Object { $_ -gt 0 } | ForEach-Object { [char]$_ }) -join '').Trim()
        $mk = (($mon.ManufacturerName | Where-Object { $_ -gt 0 } | ForEach-Object { [char]$_ }) -join '').Trim()
        $yr = $mon.YearOfManufacture
        if ($nm -or $mk) { Row 'Монитор' ('{0} {1}{2}' -f $mk, $nm, $(if ($yr) { ", $yr г." } else { '' })) }
    }

    # ---- Диски ----
    Head 'Диски'
    $sysNum = (Get-Partition -DriveLetter $env:SystemDrive[0] -ErrorAction SilentlyContinue).DiskNumber
    $smart = @{}; foreach ($sp in Q MSStorageDriver_FailurePredictStatus 'root\wmi') { $smart["$($sp.InstanceName)".ToUpper()] = $sp.PredictFailure }
    $anyBad = $false
    foreach ($d in Get-PhysicalDisk -ErrorAction SilentlyContinue | Sort-Object DeviceId) {
        $kind = "$($d.MediaType)"; if ($kind -eq 'SSD') { $kind = 'SSD' } elseif ($kind -eq 'HDD') { $kind = 'жёсткий диск (HDD)' } elseif ($d.BusType -eq 'USB') { $kind = 'флешка/USB' } else { $kind = 'тип не определился' }
        $mark = ''; if ("$($d.DeviceId)" -eq "$sysNum") { $mark = '  ' + [char]0x25C4 + ' Windows' }
        Row ('Диск ' + $d.DeviceId) ('{0}, {1:N0} ГБ, {2}, {3}{4}' -f "$($d.FriendlyName)".Trim(), ($d.Size / 1GB), $kind, $d.BusType, $mark)
        $h = "$($d.HealthStatus)"; $hc = 'Green'; $ht = 'исправен'
        if ($h -eq 'Warning') { $hc = 'Yellow'; $ht = 'есть предупреждения' } elseif ($h -eq 'Unhealthy') { $hc = 'Red'; $ht = 'ПЛОХОЙ — скорее сохрани данные'; $anyBad = $true } elseif (-not $h) { $hc = 'DarkGray'; $ht = 'не определилось' }
        $rc = $null; try { $rc = $d | Get-StorageReliabilityCounter -ErrorAction Stop } catch {}
        $extra = @()
        if ($rc) {
            if ($rc.Temperature) { $extra += "$($rc.Temperature) °C" }
            if ($rc.PowerOnHours) { $extra += ('наработка {0:N0} ч' -f $rc.PowerOnHours) }
            if ($null -ne $rc.Wear -and $kind -eq 'SSD') { $extra += "износ $($rc.Wear) %"; if ($rc.Wear -ge 80) { $hc = 'Yellow'; $ht = 'сильно изношен' } }
            if ($rc.ReadErrorsUncorrected -gt 0) { $extra += "ошибок чтения $($rc.ReadErrorsUncorrected)"; $hc = 'Yellow' }
        }
        Row '  состояние' ($ht + $(if ($extra.Count) { ', ' + ($extra -join ', ') } else { '' })) $hc
    }
    if (@($smart.Values | Where-Object { $_ }).Count) { Note 'SMART предупреждает о скором отказе диска! Сначала сохрани данные клиента.' 'Red'; $anyBad = $true }
    if (-not $anyBad) { Note 'Диски в порядке по данным самой Windows (SMART).' 'Green' }

    # ---- Батарея ----
    if ($bat.Count) {
        Head 'Батарея'
        $des = Q BatteryStaticData 'root\wmi' | Select-Object -First 1
        $full = Q BatteryFullChargedCapacity 'root\wmi' | Select-Object -First 1
        Row 'Заряд сейчас' ("$($bat[0].EstimatedChargeRemaining) %")
        if ($des -and $full -and $des.DesignedCapacity -gt 0) {
            $hp = [math]::Round($full.FullChargedCapacity * 100 / $des.DesignedCapacity)
            if ($hp -gt 100) { $hp = 100 }
            Row 'Здоровье батареи' ("$hp % от новой ({0:N0} из {1:N0} мВт·ч)" -f $full.FullChargedCapacity, $des.DesignedCapacity) $(if ($hp -lt 50) { 'Red' } elseif ($hp -lt 75) { 'Yellow' } else { 'Green' })
            if ($hp -lt 50) { Note 'Батарея сильно изношена — менять.' 'Yellow' }
        }
    }

    # ---- Сеть и звук ----
    Head 'Сеть и звук'
    foreach ($na in Get-NetAdapter -Physical -ErrorAction SilentlyContinue) {
        $st = if ($na.Status -eq 'Up') { 'подключён, ' + $na.LinkSpeed } elseif ($na.Status -eq 'Disconnected') { 'не подключён' } else { "$($na.Status)" }
        Row ("$($na.Name)") ('{0} — {1}' -f "$($na.InterfaceDescription)".Trim(), $st) $(if ($na.Status -eq 'Up') { 'Green' } else { 'White' })
    }
    foreach ($sd in Q Win32_SoundDevice) { Row 'Звук' "$($sd.Name)".Trim() $(if ($sd.Status -eq 'OK') { 'White' } else { 'Yellow' }) }
    $errDev = @(Q Win32_PnPEntity | Where-Object { $_.ConfigManagerErrorCode -ne 0 -and $_.ConfigManagerErrorCode -ne 22 })
    if ($errDev.Count) { Note ('Устройств без драйвера или с ошибкой: {0} ({1})' -f $errDev.Count, (($errDev | Select-Object -First 3 | ForEach-Object { "$($_.Name)".Trim() }) -join '; ')) 'Yellow' } else { Note 'Все устройства с драйверами, ошибок нет.' 'Green' }

    RepAdd 'Что внутри ПК' $out
    Write-Host ''
    Good 'Добавлено в отчёт мастеру (отправится при выходе, на этом ПК ничего не сохраняется).'
    Write-Host '   ' -NoNewline; Write-Host ' Enter ' -BackgroundColor DarkBlue -ForegroundColor White -NoNewline; Write-Host '  в меню    ' -ForegroundColor DarkGray -NoNewline
    Write-Host ' 2 ' -BackgroundColor DarkCyan -ForegroundColor White -NoNewline; Write-Host '  что докупить (апгрейд): ' -ForegroundColor DarkGray -NoNewline
    $a = "$(Read-Host)".Trim()
    if ($a -eq '2') { Upgrade-PC }
}
function Upgrade-PC([switch]$Short) {
    if (-not $Short) { Banner 'Апгрейд' }
    Write-Host ''; Write-Host '========== АПГРЕЙД: ЧТО ЗА ПК И ЧТО ДОКУПИТЬ ==========' -ForegroundColor White
    $out = New-Object System.Collections.Generic.List[string]
    function Line([string]$t, [string]$c = 'Gray') { Write-Host "   $t" -ForegroundColor $c; $out.Add($t) }
    $cs = Get-CimInstance Win32_ComputerSystem
    $cpu = Get-CimInstance Win32_Processor | Select-Object -First 1
    $mb = Get-CimInstance Win32_BaseBoard
    $bios = Get-CimInstance Win32_BIOS
    $ch = @((Get-CimInstance Win32_SystemEnclosure).ChassisTypes)
    $laptop = [bool](($ch | Where-Object { $_ -in 8, 9, 10, 11, 12, 14, 18, 21, 30, 31, 32 }) -or (Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue))
    $kind = 'настольный ПК'; if ($laptop) { $kind = 'ноутбук' }
    $biosYear = 0; if ($bios.ReleaseDate) { $biosYear = $bios.ReleaseDate.Year }

    Line ("Компьютер: {0} {1} ({2})" -f $cs.Manufacturer, $cs.Model, $kind) 'White'
    Line ("Материнская плата: {0} {1}, BIOS {2} ({3})" -f $mb.Manufacturer, $mb.Product, $bios.SMBIOSBIOSVersion, $biosYear)
    $sock = "$($cpu.SocketDesignation)".Trim()
    if ($sock -notmatch 'AM\d|FM\d|LGA|BGA|PGA|TR\d|sTR|STRX') {
        $sock = 'не определился (смотри модель платы)'
        if ($cpu.Name -match 'FX-|Phenom|Athlon\(tm\) II|Athlon II|Sempron') { $sock = 'AM3/AM3+ (по модели процессора)' }
        elseif ($cpu.Name -match 'Ryzen') { $sock = 'AM4/AM5 (по модели процессора)' }
    }
    Line ("Процессор: {0} — {1} ядер / {2} потоков, сокет {3}" -f $cpu.Name.Trim(), $cpu.NumberOfCores, $cpu.NumberOfLogicalProcessors, $sock)

    # Память
    $sticks = @(Get-CimInstance Win32_PhysicalMemory)
    $arr = Get-CimInstance Win32_PhysicalMemoryArray | Where-Object { $_.Use -eq 3 } | Select-Object -First 1
    $slots = 0; if ($arr) { $slots = [int]$arr.MemoryDevices }
    $maxGB = 0; if ($arr -and $arr.MaxCapacityEx) { $maxGB = [math]::Round($arr.MaxCapacityEx / 1MB) }
    $types = @{ 20 = 'DDR'; 21 = 'DDR2'; 24 = 'DDR3'; 26 = 'DDR4'; 34 = 'DDR5'; 35 = 'LPDDR5'; 30 = 'LPDDR4' }
    $ff = @{ 8 = 'DIMM (для ПК)'; 12 = 'SO-DIMM (для ноутбука)' }
    $totalGB = [math]::Round(($sticks | Measure-Object Capacity -Sum).Sum / 1GB)
    $type = ''; $form = ''; $speed = 0
    if ($sticks.Count) { $type = $types[[int]$sticks[0].SMBIOSMemoryType]; $form = $ff[[int]$sticks[0].FormFactor]; $speed = ($sticks | Measure-Object Speed -Maximum).Maximum }
    if (-not $type -and $sticks.Count) {
        $pn = ($sticks | ForEach-Object { "$($_.PartNumber) $($_.Description)" }) -join ' '
        if ($pn -match 'DDR5|PC5') { $type = 'DDR5' }
        elseif ($pn -match 'DDR4|PC4|2133|2400|2666|2933|3200') { $type = 'DDR4' }
        elseif ($pn -match 'DDR3|PC3|1066|1333|1600|1866|10600|12800|8500') { $type = 'DDR3' }
        elseif ($pn -match 'DDR2|PC2|667|5300|6400') { $type = 'DDR2' }
        elseif ($cpu.Name -match 'FX-|Phenom II|Athlon II') { $type = 'DDR3' }
    }
    if ($type -eq 'DDR3' -and $speed -gt 0 -and $speed -lt 800) { $speed = $speed * 2 }
    if (-not $type) { $type = '(тип не определился — смотри наклейку на планке)' }
    Line ("Память: {0} ГБ {1} {2} МГц, {3}" -f $totalGB, $type, $speed, $form)
    foreach ($m in $sticks) { Line ("   слот {0}: {1} ГБ {2} {3}" -f $m.DeviceLocator, [math]::Round($m.Capacity / 1GB), "$($m.Manufacturer)".Trim(), "$($m.PartNumber)".Trim()) }
    $maxTxt = "$maxGB ГБ"; if ($maxGB -le 0) { $maxTxt = 'неизвестен (смотри на сайте платы)' }
    if ($slots) { Line ("   слотов всего: {0}, свободно: {1}, максимум для платы: {2}" -f $slots, [math]::Max(0, $slots - $sticks.Count), $maxTxt) }
    $tb = ("$type" -split ' ')[0]
    if ($tb -match '^DDR\d$') { Line ("   Подходит только {0} {1}. Другие типы (DDR3/DDR4/DDR5) сюда не встанут — другой разъём." -f $tb, ("$form" -split ' ')[0]) 'Cyan' }

    # Видео
    $gpus = @(Get-CimInstance Win32_VideoController)
    $vram = @{}
    Get-ChildItem 'HKLM:\SYSTEM\ControlSet001\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}' -ErrorAction SilentlyContinue | ForEach-Object {
        $pp = Get-ItemProperty $_.PSPath -ErrorAction SilentlyContinue
        if ($pp.DriverDesc -and $pp.'HardwareInformation.qwMemorySize') { $vram[$pp.DriverDesc] = [math]::Round([int64]$pp.'HardwareInformation.qwMemorySize' / 1GB, 1) }
    }
    $discrete = $false
    foreach ($g in $gpus) {
        $gb = $vram[$g.Name]; if (-not $gb -and $g.AdapterRAM) { $gb = [math]::Round($g.AdapterRAM / 1GB, 1) }
        $isInt = $g.Name -match 'Intel\(R\) (UHD|HD|Iris)|Intel.*Graphics|Radeon\(TM\) Graphics|Radeon Vega|Microsoft Basic'
        if (-not $isInt) { $discrete = $true }
        $w = 'встроенная'; if (-not $isInt) { $w = 'отдельная' }
        Line ("Видеокарта: {0} ({1} ГБ, {2})" -f $g.Name, $gb, $w)
    }

    # Диски
    $sysNum = (Get-Partition -DriveLetter $env:SystemDrive[0] -ErrorAction SilentlyContinue).DiskNumber
    $sysHDD = $false; $hasNVMe = $false
    foreach ($d in Get-PhysicalDisk -ErrorAction SilentlyContinue | Where-Object { $_.BusType -ne 'USB' }) {
        $sys = ''; if ("$($d.DeviceId)" -eq "$sysNum") { $sys = ' ← здесь Windows'; if ($d.MediaType -eq 'HDD') { $sysHDD = $true } }
        if ($d.BusType -eq 'NVMe') { $hasNVMe = $true }
        Line ("Диск: {0}, {1:N0} ГБ, {2} {3}{4}" -f $d.FriendlyName, ($d.Size / 1GB), $d.MediaType, $d.BusType, $sys)
    }
    Line 'Блок питания: Windows его не видит. Мощность смотри на наклейке блока (ватты, W).'

    # Windows 11
    $tpm = Get-Tpm -ErrorAction SilentlyContinue
    $tpmOk = $tpm -and $tpm.TpmPresent
    $sb = $false; try { $sb = Confirm-SecureBootUEFI -ErrorAction Stop } catch {}
    $w11 = 'нет TPM — официально Windows 11 не встанет (с флешки мастера можно в обход)'
    if ($tpmOk) { $w11 = 'есть TPM — Windows 11 подходит' }
    Line "Windows 11: $w11"

    # ---- Советы ----
    Write-Host ''; Write-Host '   ЧТО МОЖНО УЛУЧШИТЬ (сверху — самое полезное):' -ForegroundColor White; $out.Add(''); $out.Add('ЧТО МОЖНО УЛУЧШИТЬ:')
    $old = ($cpu.NumberOfLogicalProcessors -lt 4) -or ($biosYear -gt 0 -and $biosYear -lt 2013) -or ($type -in 'DDR', 'DDR2')
    $n = 0
    $script:buyList = New-Object System.Collections.Generic.List[string]
    function Tip([string]$worth, [string]$t, [string]$buy = '') { if ($buy -and -not $script:buyList.Contains($buy)) { $script:buyList.Add($buy) }; $script:tipN++; $c = 'Green'; if ($worth -eq 'средний') { $c = 'Yellow' } elseif ($worth -eq 'маленький') { $c = 'DarkGray' }; Write-Host ("   {0}. [смысл: {1}] {2}" -f $script:tipN, $worth, $t) -ForegroundColor $c; $out.Add(("{0}. [смысл: {1}] {2}" -f $script:tipN, $worth, $t)) }
    $script:tipN = 0
    if ($sysHDD) {
        if ($laptop) { Tip 'большой' 'Поставить SSD вместо жёсткого диска: SATA SSD 2.5" 256-512 ГБ подходит почти в любой ноутбук. Windows станет в 3-5 раз быстрее. Перенос Windows: меню «Диски» → «Перенести всю Windows».' 'ssd_sata' }
        else { Tip 'большой' 'Поставить SSD под Windows: SATA SSD 2.5" 256-512 ГБ (подключается к любой плате). Если на плате есть слот M.2 — NVMe ещё быстрее (проверь модель платы). Windows станет в 3-5 раз быстрее.' 'ssd_sata' }
    }
    $ramKey = ''; if ($type -eq 'DDR3' -and $form -like 'DIMM*') { $ramKey = 'ram_ddr3_8' } elseif ($type -eq 'DDR4' -and $form -like 'DIMM*') { $ramKey = 'ram_ddr4_8' }
    if ($totalGB -lt 8) {
        $free = $slots - $sticks.Count
        $what = "$type $form"
        if ($free -gt 0) { Tip 'большой' ("Добавить память: свободных слотов {0}. Купить {1} 8 ГБ, частота {2} МГц (лучше такую же, как стоит). Будет {3} ГБ." -f $free, $what, $speed, ($totalGB + 8)) $ramKey }
        elseif ($slots -gt 0) {
            $sizes = @($sticks | ForEach-Object { [math]::Round($_.Capacity / 1GB) } | Sort-Object)
            $small = $sizes[0]; $big = $sizes[-1]
            if ($small -lt $big) { Tip 'большой' ("Память: свободных слотов нет. Заменить планку {0} ГБ на {1} ГБ ({2}, {3} МГц или 1600). Будет {4} ГБ и двухканальный режим. Дешёвый и самый заметный апгрейд." -f $small, $big, $what, $speed, ($big * $sizes.Count)) $(if ($type -eq 'DDR3' -and $big -eq 4) { 'ram_ddr3_4' } else { $ramKey }) }
            else { Tip 'большой' ("Память: свободных слотов нет. Заменить планки на {0} по 8 ГБ, если плата держит 16 ГБ (смотри максимум на сайте платы)." -f $what) }
        }
        else { Tip 'большой' "Памяти мало ($totalGB ГБ). Тип: $what. Если память в ноутбуке впаяна в плату — добавить нельзя." }
    } elseif ($totalGB -lt 16 -and -not $old) {
        if ($sticks.Count -eq 1 -and $slots -ge 2) { Tip 'средний' ("Поставить вторую такую же планку ({0} {1} ГБ {2} МГц): будет {3} ГБ и двухканальный режим (+10-20% в играх)." -f $type, [math]::Round($sticks[0].Capacity / 1GB), $speed, ($totalGB * 2)) }
        else { Tip 'средний' ("До 16 ГБ памяти ({0} {1}) — полезно для игр и браузера с кучей вкладок." -f $type, $form) }
    }
    if ($sticks.Count -eq 1 -and $slots -ge 2 -and $totalGB -ge 16) { Tip 'средний' 'Стоит одна планка памяти — вторая такая же включит двухканальный режим (+10-20% в играх).' }
    if (-not $laptop -and -not $discrete) {
        if ($old) { Tip 'маленький' 'Видеокарты нет, но платформа старая — новая видеокарта упрётся в процессор. Тут выгоднее копить на новый ПК.' }
        else { Tip 'средний' 'Видеокарты нет (только встроенная). Для игр поставь отдельную видеокарту в слот PCI-Express x16. Сначала посмотри мощность блока питания на наклейке: для простой карты хватит 450-500 W.' }
    }
    $weakGpu = @($gpus | Where-Object { $_.Name -match 'HD ?(5[0-6]\d0|6[0-5]\d0|7[0-5]\d0|8[0-5]\d0)|R5 2[0-4]\d|GT ?(2[0-4]0|4[0-4]0|5[0-2]0|6[0-3]0|7[0-3]0|10[0-3]0)|GeForce 210|Quadro (NVS|K[0-6]00)' })
    if (-not $laptop -and $discrete -and $weakGpu.Count) {
        $gn = $weakGpu[0].Name.Trim()
        Tip 'средний' ("Для игр: видеокарта {0} — офисная, для игр слабая. Поставить б/у GTX 1050 Ti 4 ГБ: в играх в разы быстрее, доп. питание ей не нужно (до 75 W), подходит в слот PCI-Express x16. {1}" -f $gn, $(if ($old) { 'Старый процессор её немного придержит, но разница всё равно огромная.' } else { '' })) 'gpu_1050ti'
    }
    if ($laptop) { Tip 'маленький' 'В ноутбуке процессор и видеокарту не меняют. Можно: SSD, память (если не впаяна), чистка от пыли и новая термопаста.' }
    elseif ($old -and $cpu.NumberOfCores -le 2 -and $cpu.Name -match 'Phenom|Athlon|Sempron') { Tip 'средний' 'Процессор: на эту плату можно дёшево поставить б/у 6-ядерный AMD FX-6300 (95 W) или Phenom II X4 (95 W). Многозадачность станет в 2-3 раза лучше. Процессор на 125 W не ставить. Список подходящих — на сайте платы (CPU Support). Дальше апгрейдить старую плату смысла нет.' 'cpu_fx6300' }
    elseif ($old) { Tip 'маленький' 'Процессор и плата старые. Менять процессор нет смысла — выгоднее новая плата+процессор+память или новый ПК. SSD и память всё равно помогут.' }
    else { Tip 'средний' ("Процессор можно поменять только на подходящий для платы {0} {1} (тот же сокет {2}). Список подходящих — на сайте производителя платы, раздел CPU Support. Обнови BIOS перед заменой." -f $mb.Manufacturer, $mb.Product, $cpu.SocketDesignation) }
    if (-not $sysHDD -and $totalGB -ge 16 -and $discrete) { Tip 'маленький' 'Компьютер уже хорошо собран. Если тормозит — дело скорее в Windows (пункт 1 меню), пыли или перегреве.' }

    # ---- Цены (берутся с GitHub, у каждой цены дата) ----
    $pr = Get-Prices
    $links = @()
    if ($script:buyList.Count -and $pr) {
        Write-Host ''; Write-Host ("   ЦЕНЫ (ориентир на {0}{1}):" -f $pr.updated, $(if ($pr.local) { ', без интернета — сохранённые' } else { '' })) -ForegroundColor White
        $out.Add(''); $out.Add("ЦЕНЫ (ориентир на $($pr.updated)):")
        $sum = 0
        foreach ($k in $script:buyList) {
            $it = $pr.items.$k; if (-not $it) { continue }
            $l = "   - {0}: {1}" -f $it.name, $it.price
            Write-Host $l -ForegroundColor Cyan; $out.Add($l.Trim())
            if ($it.min) { $sum += [int]$it.min }
            $qe = [uri]::EscapeDataString($it.q)
            $links += [pscustomobject]@{ name = $it.name; hot = "https://hotline.ua/ua/sr/?q=$qe"; olx = "https://www.olx.ua/uk/list/q-$(($it.q -replace ' ', '-'))/" }
            $out.Add("     Hotline (новые): https://hotline.ua/ua/sr/?q=$qe"); $out.Add("     OLX (б/у): https://www.olx.ua/uk/list/q-$(($it.q -replace ' ', '-'))/")
        }
        if ($sum -gt 0) { $l = "   Всё вместе — от $sum грн (б/у, без того, где цена «смотри по ссылке»)."; Write-Host $l -ForegroundColor Green; $out.Add($l.Trim()) }
    }
    RepAdd 'Апгрейд' $out
    Write-Host ''; Info 'Добавлено в отчёт мастеру (с ссылками на магазины).'
    if ($Short) { return }
    if ($links.Count) {
        $a = Read-Host '  Enter — открыть свежие цены в магазинах (Hotline и OLX), 0 — дальше'
        if ($a.Trim() -ne '0') { foreach ($ln in $links) { Start-Process $ln.hot; Start-Sleep -Milliseconds 400; Start-Process $ln.olx; Start-Sleep -Milliseconds 400 } }
    }
    if (-not $laptop -and $mb.Product -and (Ask 'Открыть в браузере список процессоров, подходящих к этой плате?')) {
        $q = [uri]::EscapeDataString("$($mb.Manufacturer) $($mb.Product) CPU support list")
        Start-Process "https://www.google.com/search?q=$q"
    }
    Pause-Key
}

# ========================= ДИСКИ =========================
function Show-Volumes {
    $vols = @(Get-Partition -ErrorAction SilentlyContinue | Where-Object { $_.DriveLetter -and $_.DriveLetter -ne [char]0 } | ForEach-Object {
        $v = Get-Volume -Partition $_ -ErrorAction SilentlyContinue
        if ($v) { [pscustomobject]@{ L = "$($_.DriveLetter)"; Disk = $_.DiskNumber; Part = $_.PartitionNumber; Label = $v.FileSystemLabel; SizeGB = [math]::Round($_.Size / 1GB, 1); FreeGB = [math]::Round($v.SizeRemaining / 1GB, 1); FS = $v.FileSystem; Type = $v.DriveType } }
    } | Sort-Object L)
    Write-Host ''
    foreach ($x in $vols) {
        $m = ''; $mc = 'DarkGray'; if ("$($x.L):" -eq $env:SystemDrive) { $m = '' + [char]0x25C4 + ' Windows'; $mc = 'Cyan' } elseif ($x.Type -eq 'Removable') { $m = '(флешка)' }
        $lab = "$($x.Label)"; if ($lab.Length -gt 14) { $lab = $lab.Substring(0, 13) + [char]0x2026 }
        Write-Host '    ' -NoNewline; Write-Host (" $($x.L): ") -BackgroundColor DarkBlue -ForegroundColor White -NoNewline
        Write-Host (' {0,-14} ' -f $lab) -NoNewline
        $part = 0; if ($x.SizeGB -gt 0) { $part = ($x.SizeGB - $x.FreeGB) / $x.SizeGB }
        Bar $part 16
        Write-Host ('  свободно {0,6:N1} из {1,6:N1} ГБ  ' -f $x.FreeGB, $x.SizeGB) -NoNewline
        Write-Host $m -ForegroundColor $mc
    }
    foreach ($d in Get-Disk | Where-Object { $_.LargestFreeExtent -gt 1GB }) { Write-Host '    ' -NoNewline; Write-Host ' + ' -BackgroundColor DarkCyan -ForegroundColor White -NoNewline; Write-Host (" диск №{0}: есть нераспределённое место {1:N1} ГБ" -f $d.Number, ($d.LargestFreeExtent / 1GB)) -ForegroundColor Cyan }
    return $vols
}
function Change-Letter {
    Say 'Сменить букву диска'
    Info 'Букву диска с Windows (C:) поменять нельзя — Windows перестанет загружаться.'
    Bad 'Если на диске стоят программы или игры, после смены буквы их ярлыки могут перестать работать.'
    $vols = Show-Volumes
    $old = (Read-Host 'Какой диск (буква)').Trim().TrimEnd(':').ToUpper()
    if (-not $old) { return }
    $v = $vols | Where-Object { $_.L -eq $old }
    if (-not $v) { Bad 'Нет такого диска.'; Pause-Key; return }
    if ("${old}:" -eq $env:SystemDrive) { Bad 'Это диск с Windows, его букву менять нельзя.'; Pause-Key; return }
    $used = @(Get-PSDrive -PSProvider FileSystem | ForEach-Object { $_.Name.ToUpper() })
    $freeL = @([char[]](68..90) | ForEach-Object { "$_" } | Where-Object { $used -notcontains $_ })
    Info ('Свободные буквы: ' + ($freeL -join ' '))
    $new = (Read-Host 'Новая буква').Trim().TrimEnd(':').ToUpper()
    if ($freeL -notcontains $new) { Bad 'Эта буква занята или не подходит.'; Pause-Key; return }
    if (-not (Ask "Сменить ${old}: на ${new}:?")) { return }
    try {
        Set-Partition -DriveLetter $old -NewDriveLetter $new -ErrorAction Stop
        Add-Undo ([pscustomobject]@{ type = 'letter'; old = $old; new = $new; when = (Get-Date).ToString('s') })
        Good "готово: теперь это диск ${new}: (вернуть — пункт «Вернуть как было»)"
    } catch { Bad "Не получилось: $($_.Exception.Message)" }
    Pause-Key
}
function Resize-Disk {
    Say 'Изменить размер диска (раздела)'
    Info 'Уменьшить — освобождает место, из него можно сделать новый диск (например D:).'
    Info 'Увеличить — можно только если СРАЗУ ЗА этим разделом есть нераспределённое место.'
    Bad 'Перед изменением размера важные файлы лучше скопировать. Обычно всё проходит без потерь, но 100% гарантии нет никогда.'
    $vols = Show-Volumes
    Write-Host ''
    Write-Host '   1 — уменьшить или увеличить раздел'
    Write-Host '   2 — сделать новый диск из нераспределённого места'
    Write-Host '   3 — открыть стандартное «Управление дисками» Windows'
    switch ((Read-Host 'Выбор').Trim()) {
        '1' {
            $l = (Read-Host 'Какой диск (буква)').Trim().TrimEnd(':').ToUpper()
            $p = Get-Partition -DriveLetter $l -ErrorAction SilentlyContinue
            if (-not $p) { Bad 'Нет такого диска.'; Pause-Key; return }
            $bl = Get-BitLockerVolume -MountPoint "${l}:" -ErrorAction SilentlyContinue
            if ($bl -and $bl.ProtectionStatus -eq 'On') { Bad 'Диск зашифрован BitLocker. Сначала приостанови защиту.'; Pause-Key; return }
            $sz = Get-PartitionSupportedSize -DriveLetter $l
            $minGB = [math]::Ceiling($sz.SizeMin / 1GB + 1); $maxGB = [math]::Floor($sz.SizeMax / 1GB); $curGB = [math]::Round($p.Size / 1GB, 1)
            Info "Сейчас: $curGB ГБ. Можно от $minGB до $maxGB ГБ."
            if ($maxGB -le $curGB -and $minGB -ge $curGB) { Bad 'Размер этого раздела сейчас менять нельзя.'; Pause-Key; return }
            $want = (Read-Host 'Новый размер в ГБ').Trim() -replace ',', '.'
            $w = 0.0; if (-not [double]::TryParse($want, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$w)) { Bad 'Нужно число.'; Pause-Key; return }
            if ($w -lt $minGB -or $w -gt $maxGB) { Bad "Нужно от $minGB до $maxGB."; Pause-Key; return }
            if ("${l}:" -eq $env:SystemDrive -and $w -lt $curGB -and ($w - ($curGB - (Get-Volume -DriveLetter $l).SizeRemaining / 1GB)) -lt 20) { Bad 'На диске Windows оставь хотя бы 20 ГБ свободными, иначе всё будет тормозить.'; Pause-Key; return }
            if (-not (Ask "Изменить размер ${l}: с $curGB ГБ на $w ГБ?")) { return }
            if ((Make-RestorePoint) -eq $false) { return }
            try { Resize-Partition -DriveLetter $l -Size ([int64]($w * 1GB)) -ErrorAction Stop; Good "готово: ${l}: теперь $w ГБ" }
            catch { Bad "Не получилось: $($_.Exception.Message)"; Info 'Ничего не изменено. Можно попробовать через «Управление дисками» (пункт 3).' }
            if ($w -lt $curGB) { Info 'Освободилось место. Сделать из него новый диск — этот же пункт, вариант 2.' }
        }
        '2' {
            $d = @(Get-Disk | Where-Object { $_.LargestFreeExtent -gt 1GB })
            if (-not $d.Count) { Bad 'Нераспределённого места нет. Сначала уменьши какой-нибудь раздел (вариант 1).'; Pause-Key; return }
            foreach ($x in $d) { Info ("диск №{0} {1}: свободно {2:N1} ГБ" -f $x.Number, $x.FriendlyName, ($x.LargestFreeExtent / 1GB)) }
            $num = (Read-Host 'Номер диска').Trim()
            $disk = $d | Where-Object { "$($_.Number)" -eq $num }
            if (-not $disk) { Bad 'Нет такого.'; Pause-Key; return }
            $label = (Read-Host 'Название нового диска (например Игры)').Trim(); if (-not $label) { $label = 'Новый' }
            Info 'Новый диск создаётся только на пустом месте. Существующие диски и файлы не трогаются.'
            if (-not (Ask ("Создать новый диск {0:N1} ГБ на диске №{1}?" -f ($disk.LargestFreeExtent / 1GB), $disk.Number))) { return }
            try {
                $np = New-Partition -DiskNumber $disk.Number -UseMaximumSize -AssignDriveLetter -ErrorAction Stop
                Format-Volume -Partition $np -FileSystem NTFS -NewFileSystemLabel $label -Confirm:$false -ErrorAction Stop | Out-Null
                Good "готово: новый диск $($np.DriveLetter): «$label»"
            } catch { Bad "Не получилось: $($_.Exception.Message)" }
        }
        '3' { Start-Process diskmgmt.msc }
    }
    Pause-Key
}
# ========================= ПОРЯДОК В ДИСКАХ =========================
function Get-FixedVols {
    @(Get-Partition -ErrorAction SilentlyContinue | Where-Object { $_.DriveLetter -and $_.DriveLetter -ne [char]0 } | ForEach-Object {
        $v = Get-Volume -Partition $_ -ErrorAction SilentlyContinue
        $dk = Get-Disk -Number $_.DiskNumber -ErrorAction SilentlyContinue
        if ($v -and $v.DriveType -eq 'Fixed' -and $dk -and $dk.BusType -ne 'USB') {
            [pscustomobject]@{ L = "$($_.DriveLetter)"; Disk = $_.DiskNumber; Part = $_.PartitionNumber; Off = $_.Offset; Size = $_.Size; Label = $v.FileSystemLabel; Free = $v.SizeRemaining; Used = ($_.Size - $v.SizeRemaining); FS = $v.FileSystem }
        }
    })
}
function Has-Programs([string]$L) {
    $hit = @(Get-ChildItem -LiteralPath "${L}:\" -Directory -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -match 'Program Files|Games|Игры|Steam|SteamLibrary|Epic|GOG|Origin|Ubisoft|Riot|Battle\.net|XboxGames' })
    if ($hit.Count) { return ($hit.Name -join ', ') }
    $exe = @(Get-ChildItem -LiteralPath "${L}:\" -Filter *.exe -Recurse -Depth 2 -File -ErrorAction SilentlyContinue | Select-Object -First 3)
    if ($exe.Count) { return 'есть программы (.exe)' }
    return ''
}
function Disk-Tidy {
    Banner 'Порядок в дисках'
    $sysL = $env:SystemDrive.Substring(0, 1)
    $vols = Get-FixedVols
    $sysDisk = ($vols | Where-Object { $_.L -eq $sysL }).Disk
    # 1. служебный раздел с буквой
    $resv = @($vols | Where-Object { $_.L -ne $sysL -and ($_.Label -match 'Зарезерв|System Reserved|Резерв|Восстанов|Recovery' -or $_.Size -lt 1.5GB) })
    # 2. кто будет D
    $dataCand = @($vols | Where-Object { $_.L -ne $sysL -and $resv.L -notcontains $_.L -and $_.Size -ge 20GB } | Sort-Object @{ e = { $_.Disk -ne $sysDisk } }, @{ e = { $_.Size }; Descending = $true })
    $dOwner = $vols | Where-Object { $_.L -eq 'D' }
    $toD = $null
    if ((-not $dOwner -or $resv.L -contains 'D') -and $dataCand.Count) { $toD = $dataCand[0] }
    $dTarget = if ($toD) { $toD.L } elseif ($dOwner -and $resv.L -notcontains 'D') { 'D' } elseif ($dataCand.Count) { $dataCand[0].L } else { '' }
    # 3. почти пустой раздел, который можно присоединить к соседу слева
    $merge = $null
    foreach ($x in ($vols | Where-Object { $_.L -ne $sysL -and $_.L -ne $dTarget -and $resv.L -notcontains $_.L -and $_.Used -lt 10GB -and $_.Size -ge 5GB })) {
        $left = $vols | Where-Object { $_.Disk -eq $x.Disk -and $_.L -ne $x.L -and $_.L -ne $sysL -and [math]::Abs(($_.Off + $_.Size) - $x.Off) -lt 16MB } | Select-Object -First 1
        if ($left -and $left.Free -gt ($x.Used + 2GB)) { $merge = [pscustomobject]@{ X = $x; Y = $left }; break }
    }
    $lonely = @($vols | Where-Object { $_.L -ne $sysL -and $_.L -ne $dTarget -and $resv.L -notcontains $_.L -and $_.Used -lt 10GB -and $_.Size -ge 5GB -and (-not $merge -or $_.L -ne $merge.X.L) })

    Write-Host ''; Write-Host '   ПЛАН:' -ForegroundColor White
    $n = 0
    foreach ($r in $resv) { $n++; Info ("{0}. Убрать букву {1}: у служебного раздела «{2}» — он не для файлов, в проводнике не нужен." -f $n, $r.L, $r.Label) }
    $userTarget = $dTarget
    if ($userTarget) { $n++; Info ("{0}. Рабочий стол, Документы и Загрузки — на диск {1}: (на C останется только Windows, скачивания пойдут на {1}:)." -f $n, $(if ($toD) { 'D' } else { $userTarget })) }
    if ($toD) { $n++; Info ("{0}. [спрошу отдельно] Диску {1}: «{2}» дать букву D:." -f $n, $toD.L, $toD.Label) }
    if ($merge) { $n++; Info ("{0}. [спрошу отдельно] Диск {1}: почти пустой ({2:N1} ГБ файлов): перенести файлы на {3}:, а место {1}: присоединить к {3}:." -f $n, $merge.X.L, ($merge.X.Used / 1GB), $merge.Y.L) }
    foreach ($o in $lonely) { Info ("   Диск {0}: почти пустой, но присоединить его к соседу нельзя (место не рядом). Оставляю как есть." -f $o.L) }
    if (-not $n) { Good 'Диски уже в порядке, менять нечего.'; Pause-Key; return }
    Info 'Файлы и программы на диске C: не трогаю, флешку не трогаю. Всё можно вернуть: главное меню → 5.'
    Write-Host ''
    $a = (Read-Host '   Enter — НАВЕСТИ ПОРЯДОК, 0 — назад').Trim()
    if ($a -eq '0') { return }
    if ((Make-RestorePoint) -eq $false) { return }

    # 1
    foreach ($r in $resv) {
        try { Remove-PartitionAccessPath -DiskNumber $r.Disk -PartitionNumber $r.Part -AccessPath "$($r.L):\" -ErrorAction Stop
              Add-Undo ([pscustomobject]@{ type = 'unletter'; old = $r.L; disk = $r.Disk; part = $r.Part; when = (Get-Date).ToString('s') }); Good "буква $($r.L): у служебного раздела убрана" }
        catch { Bad "Букву $($r.L): убрать не получилось: $($_.Exception.Message)" }
    }
    # 3 (буква D) — до переноса папок, чтобы папки сразу легли на D
    if ($toD) {
        $pg = Has-Programs $toD.L
        Write-Host ''
        Info ("Диску {0}: «{1}» дать букву D:." -f $toD.L, $toD.Label)
        if ($pg) { Bad "На $($toD.L): есть программы/игры ($pg). После смены буквы их ярлыки могут не запуститься — тогда верни букву: меню → 5." }
        if (Ask '   Сменить букву на D:?') {
            try { Set-Partition -DriveLetter $toD.L -NewDriveLetter 'D' -ErrorAction Stop; Add-Undo ([pscustomobject]@{ type = 'letter'; old = $toD.L; new = 'D'; when = (Get-Date).ToString('s') }); Good "теперь это диск D:"; $userTarget = 'D' }
            catch { Bad "Не получилось: $($_.Exception.Message)" }
        }
    }
    # 2 папки пользователя
    if ($userTarget -and (Test-Path "${userTarget}:\")) {
        Say "Переношу Рабочий стол, Документы и Загрузки на ${userTarget}:"
        $usf = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders'
        $sf = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Shell Folders'
        $defs = @(
            @{ title = 'Рабочий стол'; names = @('Desktop', '{754AC886-DF64-4CBA-86B5-F7FBF4FBCEF5}'); dir = 'Рабочий стол' },
            @{ title = 'Документы'; names = @('Personal', '{F42EE2D3-909F-4907-8871-4C22FC0BF756}'); dir = 'Документы' },
            @{ title = 'Загрузки'; names = @('{374DE290-123F-4565-9164-39C4925E467B}', '{7D83EE9B-2244-4E70-B1F5-5393042AF1E4}'); dir = 'Загрузки' }
        )
        $free = (Get-Volume -DriveLetter $userTarget).SizeRemaining
        Stop-Process -Name explorer -Force -ErrorAction SilentlyContinue; Start-Sleep -Seconds 2
        try {
            foreach ($d in $defs) {
                $raw = (Get-Item $usf).GetValue($d.names[0], $null, 'DoNotExpandEnvironmentNames')
                $src = [Environment]::ExpandEnvironmentVariables("$raw")
                if (-not $src -or -not (Test-Path -LiteralPath $src)) { continue }
                if ($src -notlike "$env:SystemDrive\*") { Info "$($d.title): уже не на C: ($src) — пропускаю"; continue }
                if ($src -match 'OneDrive') { Info "$($d.title): в OneDrive — пропускаю"; continue }
                $dst = "${userTarget}:\Мои файлы\$($d.dir)"
                $st = Get-ChildItem -LiteralPath $src -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
                if (($st.Sum + 1GB) -gt $free) { Bad "$($d.title): на ${userTarget}: мало места — пропускаю"; continue }
                New-Item -ItemType Directory -Force -Path $dst | Out-Null
                robocopy "$src" "$dst" /E /COPY:DAT /DCOPY:DAT /XJ /R:1 /W:1 /NFL /NDL /NP /NJH /NJS | Out-Null
                if ($LASTEXITCODE -ge 8) { Bad "$($d.title): ошибка копирования, оставил как было"; continue }
                $b = Get-ChildItem -LiteralPath $dst -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
                if ($b.Count -lt $st.Count -or $b.Sum -lt $st.Sum) { Bad "$($d.title): копия не совпала, оставил как было (файлы на C: не тронуты)"; continue }
                foreach ($nm in $d.names) { if ($null -ne (Get-Item $usf).GetValue($nm, $null) -or $nm -eq $d.names[0]) { Set-ItemProperty $usf -Name $nm -Value $dst -Type ExpandString; Set-ItemProperty $sf -Name $nm -Value $dst -ErrorAction SilentlyContinue } }
                $bak = "$src.backup_master"
                if (-not (Test-Path -LiteralPath $bak)) { try { Rename-Item -LiteralPath $src -NewName (Split-Path $bak -Leaf) -ErrorAction Stop } catch { $bak = '' } } else { $bak = '' }
                Add-Undo ([pscustomobject]@{ type = 'shellfolder'; title = $d.title; names = $d.names; oldRaw = "$raw"; oldPath = $src; new = $dst; bak = $bak; when = (Get-Date).ToString('s') })
                Good ("{0} → {1} ({2} файлов, проверено)" -f $d.title, $dst, $b.Count)
                $free -= $st.Sum
            }
        } finally { Start-Process explorer.exe }
        Info 'Старые копии на C: переименованы в «…backup_master». Когда проверишь, что всё на месте, их можно удалить и освободить место на C:.'
    }
    # 4 присоединить почти пустой раздел
    if ($merge) {
        $x = $merge.X; $y = $merge.Y
        Write-Host ''
        Info ("Диск {0}: — файлов {1:N1} ГБ. Перенесу их в {2}:\С_диска_{0}, проверю, потом удалю раздел {0}: и отдам его место диску {2}:." -f $x.L, ($x.Used / 1GB), $y.L)
        $pg = Has-Programs $x.L
        if ($pg) { Bad "На $($x.L): есть программы/игры ($pg) — после переноса их надо будет переустановить." }
        Bad "Удаление раздела нельзя отменить. Файлы перед этим будут скопированы и проверены."
        if (Ask ("   Перенести файлы и присоединить {0}: к {1}:?" -f $x.L, $y.L)) {
            $dst = "$($y.L):\С_диска_$($x.L)"
            New-Item -ItemType Directory -Force -Path $dst | Out-Null
            robocopy "$($x.L):\" "$dst" /E /COPY:DAT /DCOPY:DAT /XJ /R:1 /W:1 /XD '$RECYCLE.BIN' 'System Volume Information' /NFL /NDL /NP /NJH /NJS | Out-Null
            $rc = $LASTEXITCODE
            $a1 = Get-ChildItem -LiteralPath "$($x.L):\" -Recurse -Force -File -ErrorAction SilentlyContinue | Where-Object { $_.FullName -notmatch '\\(\$RECYCLE\.BIN|System Volume Information)\\' } | Measure-Object Length -Sum
            $b1 = Get-ChildItem -LiteralPath $dst -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
            if ($rc -ge 8 -or $b1.Count -lt $a1.Count -or $b1.Sum -lt $a1.Sum) { Bad "Копия не совпала ($($a1.Count) / $($b1.Count) файлов). Раздел $($x.L): НЕ удаляю, всё на месте." }
            else {
                Good "файлы перенесены и проверены: $($b1.Count) шт. → $dst"
                try {
                    Remove-Partition -DiskNumber $x.Disk -PartitionNumber $x.Part -Confirm:$false -ErrorAction Stop
                    Start-Sleep -Seconds 2; Update-HostStorageCache -ErrorAction SilentlyContinue
                    $mx = (Get-PartitionSupportedSize -DriveLetter $y.L).SizeMax
                    Resize-Partition -DriveLetter $y.L -Size $mx -ErrorAction Stop
                    Good ("готово: диск {0}: теперь {1:N1} ГБ" -f $y.L, ($mx / 1GB))
                } catch { Bad "Не получилось до конца: $($_.Exception.Message)"; Info ('Файлы в безопасности в папке на диске ' + $y.L + ':. Остаток можно доделать в «Управление дисками» (меню Диски → 6 → 3).') }
            }
        }
    }
    Write-Host ''; Show-Volumes | Out-Null
    Write-Host ''; Good 'ПОРЯДОК НАВЕДЁН.'
    Pause-Key
}
function Disk-Menu {
    while ($true) {
        Banner 'Диски: перенос и настройка'
        Section 'Твои диски'
        Show-Volumes | Out-Null
        Section 'Одной кнопкой'
        Item '7' 'НАВЕСТИ ПОРЯДОК В ДИСКАХ' 'Green' 'C — только Windows, файлы на D'
        Section 'Вручную'
        Item '1' 'Перенести программы на другой диск' 'White' 'без переустановки'
        Item '2' 'Перенести игры' 'White' 'Steam, Epic, Xbox...'
        Item '3' 'Перенести Рабочий стол / Документы / Загрузки'
        Item '4' 'Перенести всю Windows на новый диск' 'White' 'на SSD'
        Item '5' 'Сменить букву диска'
        Item '6' 'Изменить размер диска / сделать новый'
        Write-Host ''
        Item '0' 'Назад' 'DarkGray'
        switch (Choose) {
            '1' { Move-Program } '2' { Move-Games } '3' { Move-UserFolders } '4' { Move-Windows }
            '5' { Change-Letter } '6' { Resize-Disk } '7' { Disk-Tidy } default { return }
        }
    }
}


# ========================= ПОРЯДОК НА ФЛЕШКЕ =========================
# Если программа запущена с флешки: старые копии программы, старые архивы и старые версии
# образов переносятся в папку «_Старое_можно_удалить». Ничего не удаляется, твои файлы не трогаются.
function Get-KitVer([string]$file) {
    $m = Select-String -Path $file -Pattern "KitVersion = '([^']+)'" -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($m) { return $m.Matches[0].Groups[1].Value } else { return '0' }
}
function Tidy-Stick {
    $drv = (Split-Path $PSScriptRoot -Qualifier)
    if (-not $drv -or $drv -eq $env:SystemDrive) { return }
    $part = Get-Partition -DriveLetter $drv[0] -ErrorAction SilentlyContinue
    $disk = $null; if ($part) { $disk = Get-Disk -Number $part.DiskNumber -ErrorAction SilentlyContinue }
    $vol = Get-Volume -DriveLetter $drv[0] -ErrorAction SilentlyContinue
    if (-not (($disk -and $disk.BusType -eq 'USB') -or ($vol -and $vol.DriveType -eq 'Removable'))) { return }
    $root = "$drv\"
    $old = Join-Path $root '_Старое_можно_удалить'
    $moved = New-Object System.Collections.Generic.List[string]
    function Park([string]$path) {
        New-Item -ItemType Directory -Force -Path $old | Out-Null
        $name = Split-Path $path -Leaf; $dest = Join-Path $old $name; $n = 1
        while (Test-Path -LiteralPath $dest) { $dest = Join-Path $old ("{0}_{1}" -f $n, $name); $n++ }
        try { Move-Item -LiteralPath $path -Destination $dest -ErrorAction Stop; $moved.Add($name) } catch {}
    }
    # 0. Лишняя буква служебного раздела Ventoy (VTOYEFI)
    try {
        if ($disk) {
            foreach ($p in Get-Partition -DiskNumber $disk.Number -ErrorAction SilentlyContinue) {
                $pv = $p | Get-Volume -ErrorAction SilentlyContinue
                if ($pv -and $pv.FileSystemLabel -eq 'VTOYEFI' -and $p.DriveLetter -and $p.DriveLetter -ne [char]0) {
                    $dl = $p.DriveLetter
                    Remove-PartitionAccessPath -DiskNumber $disk.Number -PartitionNumber $p.PartitionNumber -AccessPath "${dl}:\" -ErrorAction Stop
                    $moved.Add("убрал лишний диск ${dl}: — это служебная часть Ventoy, в проводнике она не нужна")
                }
            }
        }
    } catch {}
    $mainDir = Join-Path $root 'MASTER'
    $me = $PSCommandPath; $myVer = $KitVersion
    # 1. Программа должна лежать в X:\MASTER и быть самой свежей
    if ((Split-Path $PSScriptRoot -Parent).TrimEnd('\') -ne $drv -or (Split-Path $PSScriptRoot -Leaf) -ne 'MASTER') {
        New-Item -ItemType Directory -Force -Path $mainDir | Out-Null
        $target = Join-Path $mainDir 'Uskorit-Perenesti.ps1'
        if (-not (Test-Path $target) -or (VerNum (Get-KitVer $target)) -lt (VerNum $myVer)) {
            foreach ($f in Get-ChildItem $PSScriptRoot -File | Where-Object { $_.Extension -in '.ps1', '.cmd', '.txt' }) { Copy-Item $f.FullName (Join-Path $mainDir $f.Name) -Force }
            $moved.Add('программа обновлена в MASTER')
        }
    }
    $rootCmd = Join-Path $root 'ПРОВЕРИТЬ_ПК.cmd'
    $cmdText = "@echo off`r`nrem Fleshka mastera: check this PC and show what to fix`r`npowershell.exe -NoProfile -ExecutionPolicy Bypass -File `"%~dp0MASTER\Uskorit-Perenesti.ps1`" -Check`r`n"
    if (-not (Test-Path $rootCmd) -or ((Get-Content $rootCmd -Raw) -ne $cmdText)) { [IO.File]::WriteAllText("$rootCmd.new", $cmdText, [Text.Encoding]::ASCII); if ((Get-Item "$rootCmd.new").Length -gt 0) { Move-Item "$rootCmd.new" $rootCmd -Force } else { Remove-Item "$rootCmd.new" -Force -ErrorAction SilentlyContinue } }
    # 2. Старые копии программы в других папках
    $copies = Get-ChildItem $root -Recurse -Filter 'Uskorit-Perenesti.ps1' -File -ErrorAction SilentlyContinue |
        Where-Object { $_.DirectoryName -ne $mainDir -and $_.FullName -notlike "$old*" -and $_.FullName -ne $me }
    foreach ($c in $copies) {
        $top = $c.Directory; if ($top.Name -eq 'MASTER') { $top = $top.Parent }
        $kitNames = 'MASTER', 'FLESHKA', 'ventoy', 'ISO', 'ПРОВЕРИТЬ_ПК.cmd', 'ПРОЧТИ.txt', 'Инструкция.txt', 'Build-Stick.ps1', 'СОБРАТЬ_ФЛЕШКУ.cmd'
        $foreign = @(Get-ChildItem $top.FullName -Force -ErrorAction SilentlyContinue | Where-Object { $kitNames -notcontains $_.Name })
        if ($top.FullName.TrimEnd('\') -eq $drv -or $foreign.Count) {
            Park $c.FullName   # рядом есть чужие файлы — переношу только старую программу
            $oc = Join-Path $top.FullName 'ПРОВЕРИТЬ_ПК.cmd'; if ($top.FullName.TrimEnd('\') -ne $drv -and (Test-Path $oc)) { Park $oc }
        } else { Park $top.FullName }
    }
    # 3. Старые архивы набора в корне флешки
    Get-ChildItem $root -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^(master-usb|proverka-pc|fleshka-mastera)( ?\(\d+\))?\.zip$' } | ForEach-Object { Park $_.FullName }
    # 3б. Старый сборщик в корне (теперь он в MASTER) и старая папка FLESHKA от прошлых архивов
    $oldBuild = Join-Path $root 'Build-Stick.ps1'; if ((Test-Path $oldBuild) -and (Test-Path (Join-Path $mainDir 'Build-Stick.ps1'))) { Park $oldBuild }
    $oldFl = Join-Path $root 'FLESHKA'; if ((Test-Path $oldFl) -and $PSScriptRoot -notlike "$oldFl*") { Park $oldFl }
    $rootBuild = Join-Path $root 'СОБРАТЬ_ФЛЕШКУ.cmd'
    $buildText = "@echo off`r`nrem Fleshka mastera: build or update the USB stick (needs internet)`r`npowershell.exe -NoProfile -ExecutionPolicy Bypass -File `"%~dp0MASTER\Build-Stick.ps1`"`r`n"
    if ((Test-Path (Join-Path $mainDir 'Build-Stick.ps1')) -and (-not (Test-Path $rootBuild) -or ((Get-Content $rootBuild -Raw) -ne $buildText))) { [IO.File]::WriteAllText("$rootBuild.new", $buildText, [Text.Encoding]::ASCII); if ((Get-Item "$rootBuild.new").Length -gt 0) { Move-Item "$rootBuild.new" $rootBuild -Force } else { Remove-Item "$rootBuild.new" -Force -ErrorAction SilentlyContinue } }
    foreach ($o in 'ПРОЧТИ.txt', 'MASTER\3_Ускорить_и_перенести.cmd') { $op = Join-Path $root $o; if (Test-Path $op) { Park $op } }
    # 4. Старые версии образов (оставляю самую новую)
    $res = Join-Path $root 'ISO\Rescue'
    foreach ($pt in 'systemrescue-*.iso', 'rescuezilla-*.iso', 'mt86plus_*.iso') {
        $f = @(Get-ChildItem $res -Filter $pt -File -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending)
        if ($f.Count -gt 1) { $f | Select-Object -Skip 1 | ForEach-Object { Park $_.FullName } }
    }
    if ((Test-Path (Join-Path $res 'Memtest86plus.iso')) -and (Get-ChildItem $res -Filter 'mt86plus_*.iso' -ErrorAction SilentlyContinue)) { Park (Join-Path $res 'Memtest86plus.iso') }
    # 5. Пустые и битые файлы
    foreach ($f in Get-ChildItem (Join-Path $root 'ISO') -Recurse -File -ErrorAction SilentlyContinue | Where-Object { $_.Extension -eq '.iso' -and $_.Length -lt 1MB }) { Park $f.FullName }
    $parts = @(Get-ChildItem $root -Recurse -Filter '*.part' -File -ErrorAction SilentlyContinue | Where-Object { $_.FullName -notlike "$old*" })
    if ($moved.Count -or $parts.Count) {
        Say "Навёл порядок на флешке $drv"
        foreach ($m in $moved) { Info "  - $m" }
        if ($moved.Count) { Info "Старое лежит в $old — проверь и удали папку, когда захочешь." }
        if ($parts.Count) { Info ("Недокачанных файлов: {0}. Их докачает «СОБРАТЬ_ФЛЕШКУ.cmd» на ПК с интернетом." -f $parts.Count) }
        Start-Sleep -Seconds 3
    }
}

# ========================= МЕНЮ =========================

# ---- Самообновление: новый fleshka-mastera.zip в «Загрузках» или на Рабочем столе сам ставится на флешку ----
function VerNum([string]$v) { if ($v -match '^(\d{4})-(\d{2})-(\d{2})\.(\d+)$') { return [int64]("$($Matches[1])$($Matches[2])$($Matches[3])") * 1000 + [int]$Matches[4] }; return 0 }
function Self-Update {
    if ($Zamer -or $PSScriptRoot -like "$kitDir*") { return }
    $kit = Split-Path $PSScriptRoot -Parent
    if (-not (Test-Path (Join-Path $kit 'ПРОВЕРИТЬ_ПК.cmd'))) { return }
    $dirs = @("$env:USERPROFILE\Downloads", [Environment]::GetFolderPath('Desktop'))
    try { $dl = (New-Object -ComObject Shell.Application).Namespace('shell:Downloads').Self.Path; if ($dl) { $dirs = @($dl) + $dirs } } catch {}
    $zips = @($dirs | Select-Object -Unique | ForEach-Object { Get-ChildItem -LiteralPath $_ -Filter 'fleshka-mastera*.zip' -File -ErrorAction SilentlyContinue } | Sort-Object LastWriteTime -Descending)
    if (-not $zips.Count) { return }
    Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue
    $best = $null; $bestV = VerNum $KitVersion; $bestS = ''
    foreach ($z in $zips) {
        try {
            $za = [IO.Compression.ZipFile]::OpenRead($z.FullName)
            $en = $za.Entries | Where-Object { $_.FullName -eq 'MASTER/Uskorit-Perenesti.ps1' } | Select-Object -First 1
            if ($en) {
                $sr = New-Object IO.StreamReader($en.Open(), [Text.Encoding]::UTF8); $txt = $sr.ReadToEnd(); $sr.Close()
                if ($txt -match "KitVersion = '([^']+)'") { $v = VerNum $Matches[1]; if ($v -gt $bestV) { $best = $z; $bestV = $v; $bestS = $Matches[1] } }
            }
            $za.Dispose()
        } catch {}
    }
    if (-not $best) { return }
    # Сначала распаковываем во временную папку и сверяем размеры — на флешку попадают только целые файлы
    $tmp = Join-Path $env:TEMP ('mk-upd-' + [guid]::NewGuid().ToString('N'))
    $pairs = @()
    try {
        $za = [IO.Compression.ZipFile]::OpenRead($best.FullName)
        foreach ($en in $za.Entries) {
            if (-not $en.Name) { continue }
            $t = Join-Path $tmp ($en.FullName -replace '/', '\')
            New-Item -ItemType Directory -Force -Path (Split-Path $t -Parent) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($en, $t, $true)
            if ((Get-Item -LiteralPath $t).Length -ne $en.Length) { throw "файл $($en.FullName) распаковался не целиком" }
            $pairs += [pscustomobject]@{ src = $t; dst = (Join-Path $kit ($en.FullName -replace '/', '\')); len = $en.Length }
        }
        $za.Dispose()
    } catch { try { $za.Dispose() } catch {}; Bad "Архив с обновлением битый, оставляю старую версию: $($_.Exception.Message)"; return }
    $bad = @()
    foreach ($pp in $pairs) {
        try {
            New-Item -ItemType Directory -Force -Path (Split-Path $pp.dst -Parent) | Out-Null
            Copy-Item -LiteralPath $pp.src -Destination $pp.dst -Force -ErrorAction Stop
            if ((Get-Item -LiteralPath $pp.dst).Length -ne $pp.len) { $bad += $pp.dst }
        } catch { $bad += $pp.dst }
    }
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    if ($bad.Count) { Bad ("Флешка не записала {0} файл(ов) — возможно, она сбоит. Попробуй другой USB-порт или другую флешку." -f $bad.Count); return }
    Good "Обновил программу до версии $bestS — перезапускаю."
    Start-Sleep -Seconds 2
    $arg = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""; if ($Check) { $arg += ' -Check' }
    try { Stop-Transcript | Out-Null } catch {}
    Remove-Item -LiteralPath $script:trFile -Force -ErrorAction SilentlyContinue
    if (Test-Path "$env:SystemRoot\System32\conhost.exe") { Start-Process "$env:SystemRoot\System32\conhost.exe" -ArgumentList ("powershell.exe " + $arg) } else { Start-Process powershell.exe -ArgumentList $arg }
    exit
}
if ($Zamer) { Show-Zamer; Finish-Run; exit }
try { Self-Update } catch {}
try { Tidy-Stick } catch { Bad 'Порядок на флешке навести не получилось, это не мешает работе.' }
if ($Check) { Check-PC }
while ($true) {
    Banner "версия $KitVersion"
    Section 'Главное'
    Item '1' 'ПРОВЕРИТЬ И УСКОРИТЬ ПК' 'Green' 'всё сам, ты только жмёшь Enter'
    Item '6' 'Замер: было / стало' 'White' 'насколько стал быстрее'
    Item '7' 'Что внутри ПК' 'White' 'память, плата, диски, батарея — без CPU-Z'
    Section 'Ещё'
    Item '2' 'Апгрейд: что докупить' 'White' 'цены Hotline и OLX'
    Item '3' 'Диски' 'White' 'порядок, перенос, буквы, размер'
    Item '4' 'Убрать рекламу и лишние приложения'
    Item '5' 'Вернуть как было' 'White' 'откат любого шага'
    Write-Host ''
    Item '0' 'Выход' 'DarkGray'
    Write-Host ''
    Write-Host ('    ' + [char]0x2665 + ' ') -ForegroundColor Magenta -NoNewline; Write-Host 'Перед любыми изменениями создаётся точка восстановления.' -ForegroundColor DarkGray
    switch (Choose) {
        '1' { Check-PC }
        '2' { Upgrade-PC }
        '3' { Disk-Menu }
        '4' { $lt = Join-Path $PSScriptRoot 'Light-Tweaks.ps1'; if (Test-Path $lt) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $lt } else { Bad 'Нет файла Light-Tweaks.ps1 рядом с программой.'; Pause-Key } }
        '5' { Undo-Menu }
        '6' { Show-Zamer }
        '7' { Hardware-Info }
        '0' { Finish-Run; exit }
    }
}
