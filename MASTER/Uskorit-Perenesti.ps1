# Флешка мастера: ускорение рабочей Windows и перенос на другой диск.
# Правила: сначала точка восстановления, перед каждым изменением вопрос,
# журналов на ПК нет (данные для «вернуть как было» — на флешке), оригиналы не удаляются,
# пока ты сам не проверишь и не скажешь удалить.

param([switch]$Check, [switch]$Zamer, [string]$Action = '')
$KitVersion = '2026-12-19.1'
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
function Progress([int]$v, [int]$max, [string]$t) { Write-Host ("     [{0}/{1}] {2}" -f $v, $max, $t) -ForegroundColor DarkCyan }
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
$Host.UI.RawUI.WindowTitle = "Tunevo (версия $KitVersion)"
Set-Look
# Данные программы (undo.json, замеры) — на флешке, в своей папке для каждого ПК. На ПК ничего не оставляем.
function Data-Dir {
    $id = 'pc'
    try {
        $g = (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Cryptography' -Name MachineGuid -ErrorAction Stop).MachineGuid
        $sha = [Security.Cryptography.SHA256]::Create()
        $id = 'ПК_' + (-join ($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes("$g"))[0..3] | ForEach-Object { $_.ToString('x2') }))
    } catch {}
    $here = "$PSScriptRoot"
    $onPc = (-not $here) -or ($env:TEMP -and $here -like "$env:TEMP*") -or ($here -like 'C:\MasterKit*')
    if (-not $onPc) {
        $d = Join-Path $here ('_Данные_ПК\' + $id)
        try {
            New-Item -ItemType Directory -Force -Path $d -ErrorAction Stop | Out-Null
            $t = Join-Path $d '.check'; [IO.File]::WriteAllText($t, '1'); Remove-Item -LiteralPath $t -Force -ErrorAction Stop
            return $d
        } catch {}
    }
    # Запуск без флешки (одной командой) или флешка только для чтения — тогда временно C:\MasterKit
    New-Item -ItemType Directory -Force -Path 'C:\MasterKit' | Out-Null
    return 'C:\MasterKit'
}
$kitDir = Data-Dir
# Журнал не ведём: на ПК клиента ни отчётов, ни логов. Отчёт уходит только по кнопке «Отправить».
$script:trFile = Join-Path $env:TEMP ('mk-run-' + [guid]::NewGuid().ToString('N') + '.txt')
try { Get-ChildItem -LiteralPath $env:TEMP -Filter 'mk-run-*.txt' -File -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue } catch {}
$script:runStart = (Get-Date).AddSeconds(-5)
$undoFile = "$kitDir\undo.json"
# Старые версии хранили данные в C:\MasterKit — переносим на флешку, свои старые журналы убираем.
# Удаляем только свои известные файлы; папку — только если она пустая.
function Move-OldData {
    $o = 'C:\MasterKit'
    if ($kitDir -eq $o -or -not (Test-Path -LiteralPath $o)) { return }
    foreach ($n in 'undo.json', 'zamer-do.json') {
        $src = Join-Path $o $n; $dst = Join-Path $kitDir $n
        if (-not (Test-Path -LiteralPath $src)) { continue }
        try {
            if (-not (Test-Path -LiteralPath $dst)) { Copy-Item -LiteralPath $src -Destination $dst -Force -ErrorAction Stop }
            elseif ($n -eq 'undo.json') {
                $b = @(Flat (Get-Content -LiteralPath $src -Raw -Encoding UTF8 | ConvertFrom-Json))
                $a = @(); try { $a = @(Flat (Get-Content -LiteralPath $dst -Raw -Encoding UTF8 | ConvertFrom-Json)) } catch {}
                ConvertTo-Json -InputObject @($b + $a) -Depth 6 | Set-Content -LiteralPath $dst -Encoding UTF8 -ErrorAction Stop
            }
            if ((Test-Path -LiteralPath $dst) -and (Get-Item -LiteralPath $dst).Length -gt 0) { Remove-Item -LiteralPath $src -Force -ErrorAction SilentlyContinue }
        } catch {}
    }
    foreach ($n in 'speedup-log.txt', 'light-log.txt', 'log.txt') { Remove-Item -LiteralPath (Join-Path $o $n) -Force -ErrorAction SilentlyContinue }
    Get-ChildItem -LiteralPath $o -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^(Замер|Проверка_ПК|Железо|Апгрейд)_.*\.txt$' } | Remove-Item -Force -ErrorAction SilentlyContinue
    if (-not (Get-ScheduledTask -TaskName 'MasterKitZamer' -ErrorAction SilentlyContinue)) { Remove-Item -LiteralPath (Join-Path $o 'Zamer.ps1') -Force -ErrorAction SilentlyContinue }
    if (-not (Get-ScheduledTask -TaskName 'MasterKitEkran' -ErrorAction SilentlyContinue)) { Remove-Item -LiteralPath (Join-Path $o 'Ekran.ps1') -Force -ErrorAction SilentlyContinue }
    if (-not @(Get-ChildItem -LiteralPath $o -Force -ErrorAction SilentlyContinue).Count) { Remove-Item -LiteralPath $o -Force -ErrorAction SilentlyContinue }
}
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
    Say 'Отправляю отчёт (до минуты)'
    $txt = New-Object System.Collections.Generic.List[string]
    $txt.Add("Tunevo $KitVersion, отчёт от $(Get-Date -Format 'dd.MM.yyyy HH:mm')")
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
        Bad 'Не отправилось. Сфотографируй экран:'
        foreach ($l in ($txt | Where-Object { $_ -match '^==|\[(КРИТИЧНО|ВАЖНО)\]|Windows видит|Подходит только|состояние|Всего стоит|Плата|Модель' } | Select-Object -First 30)) { Write-Host "     $l" }
    }
    Write-Host ''; Read-Host '   Enter — закрыть' | Out-Null
}
function Finish-Run { try { Send-Report } catch {} }

function Wrap([string]$t, [int]$ind) {
    $w = 76; try { $w = [math]::Max(40, $Host.UI.RawUI.WindowSize.Width - 2) } catch {}
    $max = [math]::Max(20, $w - $ind); $res = @(); $cur = ''
    foreach ($word in ($t -split ' ')) {
        if ($cur -and ($cur.Length + 1 + $word.Length) -gt $max) { $res += $cur; $cur = $word } elseif ($cur) { $cur += ' ' + $word } else { $cur = $word }
    }
    $res += $cur; return ,$res
}
function Say([string]$t)  { Write-Host ''; $ls = Wrap $t 5; Write-Host ('   ' + [char]0x25BA + ' ') -ForegroundColor Magenta -NoNewline; Write-Host $ls[0] -ForegroundColor Cyan; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('     ' + $x) -ForegroundColor Cyan } }
function Info([string]$t) { $lead = ($t -replace '^(\s*).*$', '$1'); $ls = Wrap $t.TrimStart() (7 + $lead.Length); Write-Host ('     ' + [char]0x2022 + ' ' + $lead) -ForegroundColor DarkGray -NoNewline; Write-Host $ls[0]; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('       ' + $lead + $x) } }
function Good([string]$t) { $ls = Wrap $t 8; Write-Host '    ' -NoNewline; Write-Host (' ' + [char]0x221A + ' ') -BackgroundColor DarkGreen -ForegroundColor White -NoNewline; Write-Host (' ' + $ls[0]) -ForegroundColor Green; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('        ' + $x) -ForegroundColor Green } }
function Bad([string]$t)  { $ls = Wrap $t 8; Write-Host '    ' -NoNewline; Write-Host ' ! ' -BackgroundColor DarkYellow -ForegroundColor Black -NoNewline; Write-Host (' ' + $ls[0]) -ForegroundColor Yellow; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('        ' + $x) -ForegroundColor Yellow } }
function Ask([string]$q)  { $ls = Wrap $q.Trim() 16; Write-Host '    ' -NoNewline; Write-Host ' ? ' -BackgroundColor DarkMagenta -ForegroundColor White -NoNewline; for ($k = 0; $k -lt $ls.Count - 1; $k++) { Write-Host (' ' + $ls[$k]) -ForegroundColor White; Write-Host '       ' -NoNewline }; Write-Host (' ' + $ls[-1] + ' ') -ForegroundColor White -NoNewline; Write-Host '[д/н]: ' -ForegroundColor Yellow -NoNewline; $a = Read-Host; return ("$a" -match '^(д|Д|l|L|y|Y)') }
function Pause-Key        { Write-Host ''; Write-Host '   ' -NoNewline; Write-Host ' Enter ' -BackgroundColor DarkBlue -ForegroundColor White -NoNewline; Write-Host '  вернуться в меню' -ForegroundColor DarkGray -NoNewline; Read-Host | Out-Null }
function SizeGB([string]$path) {
    $s = (Get-ChildItem -LiteralPath $path -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
    if (-not $s) { $s = 0 }
    return [math]::Round($s / 1GB, 2)
}
# Windows PowerShell 5.1 отдаёт массив из ConvertFrom-Json одним куском — раскладываем по одному (и чиним вложенность прошлых версий)
function Flat($x) { if ($null -eq $x) { return }; if ($x -is [array]) { foreach ($y in $x) { Flat $y } } else { $x } }
function Load-Undo {
    foreach ($p in $undoFile, "$undoFile.bak") { if (Test-Path -LiteralPath $p) { try { $j = Get-Content -LiteralPath $p -Raw -Encoding UTF8 | ConvertFrom-Json -ErrorAction Stop; return @(Flat $j) } catch {} } }
    return @()
}
# Список отката пишу через временный файл: если флешку выдернут посреди записи, старый список останется целым (и копия .bak).
function Save-Undo($list) {
    try {
        ConvertTo-Json -InputObject @($list) -Depth 6 | Set-Content -LiteralPath "$undoFile.new" -Encoding UTF8 -ErrorAction Stop
        if (Test-Path -LiteralPath $undoFile) { Copy-Item -LiteralPath $undoFile -Destination "$undoFile.bak" -Force -ErrorAction SilentlyContinue }
        Move-Item -LiteralPath "$undoFile.new" -Destination $undoFile -Force -ErrorAction Stop
    } catch { Bad 'Не смог записать список отката на флешку (её вынули?). Вставь флешку обратно, прежде чем что-то менять дальше.' }
}
# Файлы в папке без захода по ссылкам (junction): чистка TEMP никогда не уйдёт в чужую папку по ссылке
function Get-RealFiles([string]$dir) {
    $st = New-Object System.Collections.Generic.Stack[string]; $st.Push($dir)
    while ($st.Count) {
        $d = $st.Pop(); $items = @()
        try { $items = [IO.Directory]::GetFileSystemEntries($d) } catch { continue }
        foreach ($p in $items) {
            try { $a = [IO.File]::GetAttributes($p) } catch { continue }
            if ($a -band [IO.FileAttributes]::ReparsePoint) { continue }
            if ($a -band [IO.FileAttributes]::Directory) { $st.Push($p) } else { $p }
        }
    }
}
# Старые (больше суток) временные файлы: список и общий размер. Своя временная папка Tunevo не трогается.
function Temp-Old {
    $cut = (Get-Date).AddDays(-1); $list = New-Object System.Collections.Generic.List[IO.FileInfo]
    foreach ($t in @($env:TEMP, "$env:SystemRoot\Temp") | Select-Object -Unique) {
        if (-not $t -or -not (Test-Path -LiteralPath $t)) { continue }
        foreach ($p in Get-RealFiles $t) {
            if ($p -like '*\fleshka-mastera-*') { continue }
            try { $fi = New-Object IO.FileInfo($p); if ($fi.LastWriteTime -lt $cut) { $list.Add($fi) } } catch {}
        }
    }
    return ,$list
}
function Clean-Temp {
    $list = Temp-Old; $n = $list.Count; $freed = 0L; $i = 0; $busy = 0
    foreach ($fi in $list) {
        $i++
        try { $len = $fi.Length; $fi.Delete(); $freed += $len } catch { $busy++ }   # занятые программой — пропускаю
        if ($i % 300 -eq 0) { Progress $i $n 'Удаляю временные файлы' }
    }
    Progress 1 1 ''
    Good ("временные файлы: убрал {0:N0} шт., освободил {1:N2} ГБ (занятые {2} шт. пропустил)" -f ($n - $busy), ($freed / 1GB), $busy)
}
# Старые обновления Windows через DISM: долго (10-30 минут), поэтому показываю проценты, а не молчу
function Clean-Updates {
    $tf = Join-Path $env:TEMP ("mk-dism-{0}.txt" -f (Get-Random))
    $t0 = Get-Date
    try {
        $p = Start-Process -FilePath "$env:SystemRoot\System32\Dism.exe" -ArgumentList '/Online /Cleanup-Image /StartComponentCleanup' -RedirectStandardOutput $tf -WindowStyle Hidden -PassThru
        while (-not $p.HasExited) {
            Start-Sleep -Seconds 3
            $pct = 0; try { $txt = [IO.File]::ReadAllText($tf); $m = [regex]::Matches($txt, '(\d{1,3})[.,]\d%'); if ($m.Count) { $pct = [int]$m[$m.Count - 1].Groups[1].Value } } catch {}
            $min = [int]((Get-Date) - $t0).TotalMinutes
            Progress ([math]::Min($pct, 99)) 100 ("Старые обновления Windows, проценты (идёт {0} мин, не выключай ПК)" -f $min)
        }
        Progress 1 1 ''
        if ($p.ExitCode -eq 0) { Good 'старые обновления Windows очищены' } else { Bad "Windows не дала почистить обновления (код $($p.ExitCode)). Ничего не сломано, просто пропускаю." }
    } catch { Bad "Очистку обновлений запустить не вышло: $($_.Exception.Message)" }
    finally { Remove-Item -LiteralPath $tf -Force -ErrorAction SilentlyContinue }
}
# Диск, на котором сама флешка мастера: его разделы программа никогда не трогает
$script:stickDisk = -1
# номер диска флешки нужен только инструментам дисков; в остальных действиях не трачу на это время при запуске
if (-not $Action -or $Action -eq 'disks') { try { $q = Split-Path $PSScriptRoot -Qualifier; if ($q -and $q -ne $env:SystemDrive) { $script:stickDisk = (Get-Partition -DriveLetter $q[0] -ErrorAction Stop).DiskNumber } } catch {} }
function Add-Undo($entry) { $l = @(Load-Undo) + $entry; Save-Undo $l }

$script:restoreDone = $false
function Make-RestorePoint {
    if ($script:restoreDone) { return }
    Say 'Точка восстановления (чтобы можно было откатить всё назад)'
    $srk = 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\SystemRestore'
    $oldFreq = $null; try { $oldFreq = (Get-ItemProperty $srk -Name SystemRestorePointCreationFrequency -ErrorAction Stop).SystemRestorePointCreationFrequency } catch {}
    $err = ''
    # Свежая точка (меньше часа) уже есть — например, от прошлого запуска? Повторно не делаем.
    $fr = $null; try { $fr = Get-ComputerRestorePoint -ErrorAction Stop | Sort-Object SequenceNumber | Select-Object -Last 1 } catch {}
    $frT = $null; if ($fr) { try { $frT = [Management.ManagementDateTimeConverter]::ToDateTime($fr.CreationTime) } catch {} }
    if ($frT -and $frT -gt (Get-Date).AddMinutes(-60)) { Good ("свежая точка восстановления уже есть ({0:HH:mm})" -f $frT); $script:restoreDone = $true; return $true }
    try {
        Enable-ComputerRestore -Drive "$env:SystemDrive\" -ErrorAction Stop
        Set-ItemProperty $srk -Name SystemRestorePointCreationFrequency -Value 0 -Type DWord -ErrorAction SilentlyContinue
        # В фоне и не дольше 4 минут: на старых дисках Windows может «висеть на 99%» очень долго
        $job = Start-Job -ScriptBlock { Checkpoint-Computer -Description 'Tunevo: перед изменениями' -RestorePointType MODIFY_SETTINGS -ErrorAction Stop -WarningAction SilentlyContinue }
        $end = (Get-Date).AddMinutes(4)
        while ($job.State -eq 'Running' -and (Get-Date) -lt $end) { Write-Host ("`r       создаю, жди (не дольше {0} сек)  " -f [int]($end - (Get-Date)).TotalSeconds) -ForegroundColor DarkGray -NoNewline; Start-Sleep -Seconds 2 }
        Write-Host ''
        if ($job.State -eq 'Running') { $err = 'Windows делает точку слишком долго (больше 4 минут).'; Stop-Job $job -ErrorAction SilentlyContinue }
        elseif ($job.State -eq 'Failed') { try { $err = "$($job.ChildJobs[0].JobStateInfo.Reason.Message)" } catch {} }
        Remove-Job $job -Force -ErrorAction SilentlyContinue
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
        Info 'Без неё откат Windows не сработает (меню 5 работает).'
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
    if ($freeC -lt 15) { Bad 'Мало места на C: — тормозит. Почисти или перенеси (меню 3).' }
    if ($ramGB -lt 8) { Bad 'Памяти меньше 8 ГБ. Лучшее ускорение — докупить память.' }
    Info 'Что больше всего ест память сейчас:'
    Get-Process | Sort-Object WorkingSet64 -Descending | Select-Object -First 8 |
        ForEach-Object { Info ("  {0,-28} {1,6:N0} МБ" -f $_.ProcessName, ($_.WorkingSet64 / 1MB)) }

    Say '2/8 Автозагрузка (программы, которые стартуют вместе с Windows)'
    Info 'Откроется Диспетчер задач на вкладке «Автозагрузка».'
    Info 'Отключай ненужное. Драйверы и антивирус не трогай.'
    if (Ask 'Открыть автозагрузку?') { Start-Process taskmgr.exe -ArgumentList '/0 /startup'; Read-Host 'Когда закончишь, нажми Enter' | Out-Null }

    Say '3/8 Временные файлы'
    $temps = @($env:TEMP, "$env:SystemRoot\Temp")
    $old = Temp-Old; $sz = [math]::Round((($old | Measure-Object Length -Sum).Sum) / 1GB, 2)
    Info "Временных файлов старше суток: $($old.Count) шт., ~$sz ГБ"
    if (Ask 'Удалить временные файлы?') {
        Clean-Temp
    }
    if (Ask 'Очистить старые файлы обновлений Windows (безопасно, 10-30 минут)?') { Clean-Updates }
    if (Ask 'Открыть «Очистку диска» Windows?') {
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
    if ($battery) { Info 'Ноутбук: так быстрее, но батарея садится быстрее.' }
    if (Ask 'Включить схему «Высокая производительность»?') {
        if ($cur -match '([0-9a-fA-F-]{36})') { Add-Undo ([pscustomobject]@{ type = 'power'; old = $Matches[1]; when = (Get-Date).ToString('s') }) }
        powercfg /setactive SCHEME_MIN
        if ($LASTEXITCODE -eq 0) { Good 'включена «Высокая производительность»' } else { Bad 'не получилось сменить схему' }
    }

    Say '6/8 Оптимизация дисков (TRIM для SSD, дефрагментация для HDD)'
    if (Ask 'Оптимизировать диски?') {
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
            if ($th.Count) { Bad "Угроз найдено: $($th.Count). Смотри: Безопасность Windows → Журнал." } else { Good 'угроз не найдено' }
        }
    } else { Bad 'Защитник выключен (другой антивирус). Проверь им или Emsisoft из Tools.' }

    Say '8/8 Визуальные эффекты (для слабых ПК)'
    Info 'Выбери «Наилучшее быстродействие»,'
    Info 'и включи «Сглаживание шрифтов».'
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
        Info '       отметь игры → «Переместить».'
    }
    if (Test-Path "$env:ProgramData\Epic\EpicGamesLauncher") {
        Good 'Epic Games найден'
        Info 'Epic: кнопки переноса нет. Способ без перекачки:'
        Info '  1) закрой Epic; 2) перенеси папку игры;'
        Info '  3) в Epic у игры «...» → «Удалить» (файлов там уже нет);'
        Info '  4) «Установить» → выбери папку, где лежит игра.'
        Info '     Epic докачает только недостающее.'
    }
    if (Get-AppxPackage -Name 'Microsoft.GamingApp' -ErrorAction SilentlyContinue) {
        Good 'Приложение Xbox найдено'
        Info 'Xbox: игра → «…» → Управление → Файлы → Переместить.'
    }
    if (Test-Path "${env:ProgramFiles(x86)}\GOG Galaxy") {
        Good 'GOG Galaxy найден'
        Info 'GOG: перенеси папку, в Galaxy → Импортировать папку.'
    }
    foreach ($n in 'EA Desktop', 'Ubisoft Game Launcher', 'Battle.net') {
        $p1 = "$env:ProgramFiles\Electronic Arts\$n"; $p2 = "${env:ProgramFiles(x86)}\$n"; $p3 = "${env:ProgramFiles(x86)}\Ubisoft\$n"
        if ((Test-Path $p1) -or (Test-Path $p2) -or (Test-Path $p3)) { Good "$n найден"; Info "${n}: перенеси папку и укажи её в лаунчере." }
    }
    Info ''
    Info 'Новые игры Microsoft — на другой диск: открою настройку.'
    if (Ask 'Открыть?') { Start-Process 'ms-settings:savelocations' }
    Info 'Игра без лаунчера? Перенеси пунктом 1.'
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
    if ($LASTEXITCODE -ge 8) { Bad "Ошибка копирования ($LASTEXITCODE). Оригинал цел."; return }
    $a = Get-ChildItem -LiteralPath $src -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
    $b = Get-ChildItem -LiteralPath $dst -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
    if ($a.Count -ne $b.Count -or $a.Sum -ne $b.Sum) { Bad "Копия не совпала. Оригинал цел."; return }
    try { Rename-Item -LiteralPath $src -NewName (Split-Path $bak -Leaf) -ErrorAction Stop }
    catch { Bad "Оригинал занят. Ничего не изменено."; return }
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
    Write-Host '   Папка копируется и проверяется, на старом месте —' -ForegroundColor White
    Write-Host '   «ссылка». Ярлыки работают как раньше.' -ForegroundColor White
    Write-Host '   Старая папка остаётся копией, пока не проверишь.' -ForegroundColor White
    Info 'Ищу программы...'
    $script:svcPaths = @(Get-CimInstance Win32_Service -ErrorAction SilentlyContinue | ForEach-Object { $_.PathName })
    $ok = @(); $skip = @()
    foreach ($p in Get-Programs) { $why = Why-Skip $p; if ($why) { $skip += [pscustomobject]@{ P = $p; Why = $why } } else { $ok += $p } }
    if ($skip.Count) {
        Write-Host ''; Write-Host '   Эти НЕ переношу (чтобы ничего не сломать):' -ForegroundColor Yellow
        foreach ($x in $skip) { Info ("  - {0} — {1}" -f $x.P.Name, $x.Why) }
    }
    Info 'Приложения Store: Параметры → Приложения → Переместить.'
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
    Good 'Готово. Запусти программы и проверь.'
    Info 'Всё работает? Меню 5 → удалить копию (освободит C:).'
    Info 'Что-то не так → пункт «Отменить исправления».'
    Pause-Key
}

# ========================= 4. ПАПКИ ПОЛЬЗОВАТЕЛЯ =========================
function Move-UserFolders {
    Say 'Перенос папок «Рабочий стол», «Документы», «Загрузки» и т.д.'
    Info 'Делается кнопкой самой Windows.'
    Info 'Вкладка «Расположение» → «Переместить» → папка на новом диске'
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
    Write-Host '   Windows переносится только клоном всего диска.' -ForegroundColor White
    Write-Host '   Это Rescuezilla с флешки. Сначала проверю готовность.' -ForegroundColor White
    $sysPart = Get-Partition -DriveLetter $env:SystemDrive[0]
    $sysDisk = Get-Disk -Number $sysPart.DiskNumber
    $used = 0
    foreach ($p in Get-Partition -DiskNumber $sysDisk.Number) { $v = Get-Volume -Partition $p -ErrorAction SilentlyContinue; if ($v) { $used += ($v.Size - $v.SizeRemaining) } else { $used += $p.Size } }
    Info ("Диск с Windows: №{0} {1}, {2:N0} ГБ, занято около {3:N0} ГБ" -f $sysDisk.Number, $sysDisk.FriendlyName, ($sysDisk.Size / 1GB), ($used / 1GB))
    foreach ($d in Get-Disk | Where-Object { $_.Number -ne $sysDisk.Number -and $_.BusType -ne 'USB' }) {
        $ok = 'хватит'; if ($d.Size -lt $sysDisk.Size) { $ok = 'МЕНЬШЕ старого: Rescuezilla подгонит, если данные влезут' }
        Info ("Другой диск: №{0} {1}, {2:N0} ГБ — {3}" -f $d.Number, $d.FriendlyName, ($d.Size / 1GB), $ok)
    }
    $bl = Get-BitLockerVolume -MountPoint $env:SystemDrive -ErrorAction SilentlyContinue
    if ($bl -and $bl.ProtectionStatus -eq 'On') {
        Bad 'C: зашифрован BitLocker. Перед копией приостановлю защиту.'
        if (Ask 'Приостановить BitLocker на 2 перезагрузки?') { Suspend-BitLocker -MountPoint $env:SystemDrive -RebootCount 2 | Out-Null; Good 'BitLocker приостановлен' }
    }
    Info ''
    Info 'Порядок:'
    Info ' 1) Подключи новый диск (или через USB-переходник).'
    Info ' 2) ВНИМАНИЕ: новый диск будет стёрт!'
    Info ' 3) Загрузись с флешки мастера → Rescuezilla → «Clone».'
    Info ' 4) Откуда: старый диск. Куда: новый. Сверь размеры!'
    Info ' 5) Потом поставь новый диск первым в BIOS.'
    Info ' 6) Проверь, что Windows грузится с нового диска и всё на месте.'
    Info ' 7) Только потом очищай старый диск.'
    Pause-Key
}

# ========================= 6/7. ОТКАТ И РЕЗЕРВНЫЕ КОПИИ =========================
function Undo-Menu {
    Say 'Отменить исправления: выбери, что вернуть назад'
    $list = @(Load-Undo)
    if (-not $list.Count) { Info 'Отменять нечего: Tunevo на этом ПК ничего не меняла. Есть ещё точка восстановления.'; if (Ask 'Открыть восстановление системы?') { Start-Process rstrui.exe }; Pause-Key; return }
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
        elseif ($e.type -eq 'ekran') { Info ("{0}) Экран: настройки против мигания, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'light') { Info ("{0}) Реклама и советы Windows выключены, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'wallpaper') { Info ("{0}) Обои рабочего стола, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'gamedvr') { Info ("{0}) Запись игр Xbox Game Bar выключена, {1}" -f ($i + 1), $e.when) }
        elseif ($e.type -eq 'trim') { Info ("{0}) TRIM для SSD включён, {1}" -f ($i + 1), $e.when) }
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
        Info 'Новые файлы останутся на новом месте.'
        if (Ask 'Вернуть папку на старое место?') {
            $k = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders'
            $k2 = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Shell Folders'
            if ($e.bak -and (Test-Path -LiteralPath $e.bak) -and (Test-Path -LiteralPath $e.oldPath) -and (Desk-Count $e.oldPath) -le 0) {
                Rename-Item -LiteralPath $e.oldPath -NewName ((Split-Path $e.oldPath -Leaf) + '.empty_' + (Get-Date -Format 'HHmmss')) -ErrorAction SilentlyContinue
            }
            if ($e.bak -and (Test-Path -LiteralPath $e.bak) -and -not (Test-Path -LiteralPath $e.oldPath)) { Rename-Item -LiteralPath $e.bak -NewName (Split-Path $e.oldPath -Leaf) -ErrorAction SilentlyContinue }
            if (-not (Test-Path -LiteralPath $e.oldPath)) { Bad "Старой папки нет, оставляю $($e.new)"; Pause-Key; return }
            foreach ($n in @($e.names)) { Set-ItemProperty $k -Name $n -Value $e.oldRaw -Type ExpandString; Set-ItemProperty $k2 -Name $n -Value $e.oldPath -ErrorAction SilentlyContinue }
            Restart-Shell
            Good 'вернул (Проводник перезапустился)'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list
        }
        Pause-Key; return
    }
    if ($e.type -eq 'ahci') {
        Bad 'Сначала верни в BIOS IDE, иначе Windows не запустится!'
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
    if ($e.type -eq 'light') {
        $lt = Join-Path $PSScriptRoot 'Light-Tweaks.ps1'
        if (Test-Path $lt) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $lt -Undo; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list } else { Bad 'Нет файла Light-Tweaks.ps1 рядом с программой.' }
        Pause-Key; return
    }
    if ($e.type -eq 'ekran') {
        $ek = Join-Path $PSScriptRoot 'Ekran-Migaet.ps1'
        if (Test-Path $ek) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $ek -Undo } else { Bad 'Нет файла Ekran-Migaet.ps1 рядом с программой.'; Pause-Key }
        return
    }
    if ($e.type -in 'wallpaper', 'gamedvr', 'trim') {
        if (Ask 'Вернуть как было?') { Undo-One $e; Good 'вернул'; $list = @($list | Where-Object { $_ -ne $e }); Save-Undo $list }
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
        if (-not (Test-Path -LiteralPath $e.bak)) { Bad 'Копии уже нет — верни папку вручную.'; Pause-Key; return }
        $si = Get-Item -LiteralPath $e.src -Force -ErrorAction SilentlyContinue
        if ($si -and -not ($si.Attributes -band [IO.FileAttributes]::ReparsePoint)) { Bad "$($e.src) уже обычная папка, не ссылка. Ничего не трогаю — разберись вручную."; Pause-Key; return }
        if ($si) { cmd.exe /c rmdir "$($e.src)" }   # убирается только ссылка, файлы на новом диске целы
        Rename-Item -LiteralPath $e.bak -NewName (Split-Path $e.src -Leaf)
        Good "вернул $($e.src). Копия осталась: $($e.dst)"
        $list = @($list | Where-Object { $_.src -ne $e.src }); Save-Undo $list
    } elseif ($c -eq '2') {
        $si = Get-Item -LiteralPath $e.src -Force -ErrorAction SilentlyContinue
        if (-not $si -or -not ($si.Attributes -band [IO.FileAttributes]::ReparsePoint) -or -not (Test-Path -LiteralPath $e.dst)) { Bad 'Ссылка или папка на новом диске не на месте — копию не удаляю.'; Pause-Key; return }
        if (Ask "Точно удалить $($e.bak)? Программа работает с нового диска?") {
            cmd.exe /c rd /s /q "$($e.bak)"   # rd не ходит по ссылкам внутри папки
            Good 'резервная копия удалена, место освобождено'
            $list = @($list | Where-Object { $_.src -ne $e.src }); Save-Undo $list
        }
    }
    Pause-Key
}


# ---- Лишнее в автозагрузке (то же, что «Отключить» в Диспетчере задач) ----
# ---- Обои: только стандартные картинки самой Windows, ничего не качаю ----
function Default-Wallpaper {
    $w = Join-Path $env:SystemRoot 'Web\Wallpaper'
    $f = Join-Path $w 'Windows\img0.jpg'
    if (Test-Path -LiteralPath $f) { return $f }
    $x = Get-ChildItem -LiteralPath (Join-Path $w 'Windows') -Filter '*.jpg' -File -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $x) { $x = Get-ChildItem -LiteralPath $w -Filter '*.jpg' -File -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 }
    if ($x) { return $x.FullName }
    return ''
}
function Set-Wallpaper([string]$path) {
    if (-not ('TunevoWp' -as [type])) {
        Add-Type -TypeDefinition 'using System.Runtime.InteropServices; public static class TunevoWp { [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)] public static extern bool SystemParametersInfo(int a, int b, string c, int d); }' -ErrorAction Stop
    }
    return [TunevoWp]::SystemParametersInfo(20, 0, $path, 3)   # 20 = обои рабочего стола, 3 = сохранить и сообщить системе
}
function Wallpaper-State {
    $d = Get-ItemProperty 'HKCU:\Control Panel\Desktop' -ErrorAction SilentlyContinue
    $pol = "$((Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Policies\System' -ErrorAction SilentlyContinue).Wallpaper)$((Get-ItemProperty 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Policies\System' -ErrorAction SilentlyContinue).Wallpaper)"
    $cur = "$($d.Wallpaper)"
    $has = $cur -and (Test-Path -LiteralPath $cur)
    $bg = "$((Get-ItemProperty 'HKCU:\Control Panel\Colors' -ErrorAction SilentlyContinue).Background)"
    $dark = $true; if ($bg -match '^\s*(\d+)\s+(\d+)\s+(\d+)') { $dark = ([int]$Matches[1] + [int]$Matches[2] + [int]$Matches[3]) -lt 120 }
    return [pscustomobject]@{ Has = [bool]$has; Policy = [bool]$pol; Dark = ($dark -or ($cur -and -not $has)) }
}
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
function Set-OrDrop([string]$key, [string]$name, $val, [string]$type = 'DWord') {
    if ($null -eq $val -or "$val" -eq '') { Remove-ItemProperty $key -Name $name -ErrorAction SilentlyContinue }
    else { if (-not (Test-Path $key)) { New-Item -Path $key -Force | Out-Null }; if ($type -eq 'String') { Set-ItemProperty $key -Name $name -Value "$val" } else { Set-ItemProperty $key -Name $name -Value ([int]$val) -Type DWord } }
}
function Undo-One($e) {
    switch ($e.type) {
        'wallpaper' {
            $dk = 'HKCU:\Control Panel\Desktop'
            Set-OrDrop $dk 'WallpaperStyle' $e.style 'String'; Set-OrDrop $dk 'TileWallpaper' $e.tile 'String'
            try { [void](Set-Wallpaper "$($e.old)") } catch {}
        }
        'gamedvr' {
            Set-OrDrop 'HKCU:\System\GameConfigStore' 'GameDVR_Enabled' $e.g
            Set-OrDrop 'HKCU:\Software\Microsoft\Windows\CurrentVersion\GameDVR' 'AppCaptureEnabled' $e.a
            Set-OrDrop 'HKCU:\Software\Microsoft\Windows\CurrentVersion\GameDVR' 'HistoricalCaptureEnabled' $e.h
        }
        'trim' { fsutil behavior set DisableDeleteNotify ([int]$e.old) 2>$null | Out-Null }
    }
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
            { $_ -in 'wallpaper', 'gamedvr', 'trim' } { Undo-One $e }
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
    if ($info -match 'Enabled|Включено|Увімкнено') { Good 'страховка включена: при сбое Windows сама откроет восстановление' ; return $true }
    Bad 'Среду восстановления Windows включить не получилось.'
    Info 'Не запустится Windows: флешка → Восстановление системы → точка от сегодня.'
    return $false
}
# Автозапуск проверки после перезагрузки — без окна «Разрешить?»
function Register-AfterCheck {
    # Задача запускает программу прямо с флешки. Флешки нет — задача сама себя удаляет. Копий на ПК нет.
    $exe = Join-Path (Split-Path $PSScriptRoot -Parent) 'Fleshka-Mastera.exe'
    if (Test-Path -LiteralPath $exe) { $run = "start `"`" `"$exe`" /zamer"; $chk = $exe }
    else { $run = "start `"`" powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Zamer"; $chk = $PSCommandPath }
    try {
        $act = New-ScheduledTaskAction -Execute 'cmd.exe' -Argument "/c if exist `"$chk`" ($run) else (schtasks /delete /tn MasterKitZamer /f)"
        $trg = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"; $trg.Delay = 'PT40S'
        $pr = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Highest
        Register-ScheduledTask -TaskName 'MasterKitZamer' -Action $act -Trigger $trg -Principal $pr -Force -ErrorAction Stop | Out-Null
        return $true
    } catch {
        try { Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name 'MasterKitZamer' -Value ("cmd.exe /c if exist `"$chk`" $run") -ErrorAction Stop; return $true } catch { return $false }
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
    Info 'Надёжно: точка восстановления от сегодня (файлы не трогает).'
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
        Info 'Замера «было» нет. Делаю сейчас. Потом ускорь, перезагрузи, открой снова.'
        Measure-PC | ConvertTo-Json | Set-Content -Path $f -Encoding UTF8
        Good 'замер «было» сохранён'; Pause-Key; return
    }
    $do = Get-Content $f -Raw | ConvertFrom-Json
    Unregister-ScheduledTask -TaskName 'MasterKitZamer' -Confirm:$false -ErrorAction SilentlyContinue
    if ($Zamer) { Remove-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name 'MasterKitZamer' -ErrorAction SilentlyContinue }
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
    if (-not $po.boot) { Info 'Время загрузки ещё не записано — открой через пару минут.' }
    Info 'Загрузка — от Windows до рабочего стола, без BIOS.'
    RepAdd 'Замер: было / стало' $out
    Info 'Добавлено в отчёт мастеру (отправится при выходе).'
    Write-Host ''
    Pause-Key
}

function Check-PC {
    Banner 'Проверка компьютера'
    Say 'Проверяю компьютер. Ничего не меняю, только смотрю. Обычно 10-30 секунд.'
    $found = New-Object System.Collections.Generic.List[object]
    $fixes = New-Object System.Collections.Generic.List[object]
    function Rep([int]$lvl, [string]$text) { $found.Add([pscustomobject]@{ L = $lvl; T = $text }) }   # 3 критично, 2 важно, 1 совет, 0 ок
    function Fix([string]$id, [string]$text, [bool]$auto) { if (-not ($fixes | Where-Object { $_.Id -eq $id })) { $fixes.Add([pscustomobject]@{ Id = $id; T = $text; Auto = $auto }) } }

    $os = Get-CimInstance Win32_OperatingSystem
    $cs = Get-CimInstance Win32_ComputerSystem
    $cpu = Get-CimInstance Win32_Processor | Select-Object -First 1
    $laptop = [bool](Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue)
    # Медленные проверки идут одновременно, в фоне (в этом же процессе, без файлов на ПК),
    # а быстрые — сразу. Так вся проверка занимает столько, сколько самая долгая, а не сумму.
    $bg = @{}
    # Все медленные проверки стартуют сразу и идут параллельно. Срок у каждой считается от начала проверки,
    # а не от момента, когда до неё дошла очередь: вся проверка ждёт не дольше самого большого срока (~30 сек).
    $pool = [runspacefactory]::CreateRunspacePool(1, 14); $pool.Open()
    $sync = [hashtable]::Synchronized(@{})
    $bgSw = [Diagnostics.Stopwatch]::StartNew()
    function BgStart([string]$n, [scriptblock]$sb) { $ps = [powershell]::Create(); $ps.RunspacePool = $pool; [void]$ps.AddScript($sb).AddArgument($sync); $bg[$n] = @{ P = $ps; H = $ps.BeginInvoke() } }
    function BgGet([string]$n, [int]$sec) {
        $j = $bg[$n]; if (-not $j) { return }
        $left = [int]($sec * 1000 - $bgSw.ElapsedMilliseconds); if ($left -lt 0) { $left = 0 }
        if (-not $j.H.AsyncWaitHandle.WaitOne($left)) { $script:bgLate = $true; try { [void]$j.P.BeginStop($null, $null) } catch {}; return 'TIMEOUT' }
        try { $j.P.EndInvoke($j.H) } catch {} finally { try { $j.P.Dispose() } catch {} }
    }
    BgStart 'disks' { $sn = (Get-Partition -DriveLetter $env:SystemDrive[0] -ErrorAction SilentlyContinue).DiskNumber; foreach ($d in Get-PhysicalDisk -ErrorAction SilentlyContinue) { [pscustomobject]@{ D = $d; RC = ($d | Get-StorageReliabilityCounter -ErrorAction SilentlyContinue); Sys = ("$($d.DeviceId)" -eq "$sn") } } }
    # устройства с ошибкой: Windows сама отбирает (быстрее, чем перебирать все); 22 = выключено вручную, это не ошибка
    BgStart 'pnp' { Get-CimInstance Win32_PnPEntity -Filter 'ConfigManagerErrorCode <> 0 AND ConfigManagerErrorCode <> 22' -Property Name, ConfigManagerErrorCode -ErrorAction SilentlyContinue | Select-Object Name }
    # последнее обновление Windows: из журнала (мгновенно), базы антивируса не считаются; Get-HotFix (медленный) — только если журнал пуст
    BgStart 'hotfix' {
        $w = $null
        try { $w = Get-WinEvent -FilterHashtable @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WindowsUpdateClient'; Id = 19 } -MaxEvents 60 -ErrorAction Stop | Where-Object { "$($_.Properties[0].Value)" -notmatch 'KB2267602|KB2461484|KB4052623|Defender|Security Intelligence|антивирус|Антивирус|Защитник|Захисник' } | Select-Object -First 1 } catch {}
        if ($w) { [pscustomobject]@{ InstalledOn = $w.TimeCreated } }
        else { Get-HotFix -ErrorAction SilentlyContinue | Where-Object { $_.InstalledOn } | Sort-Object InstalledOn -Descending | Select-Object -First 1 }
    }
    # DISM запускаю сам, чтобы при превышении срока остановить именно его (иначе он висел бы дальше и мешал другим чисткам)
    BgStart 'dism' {
        param($s)
        $p = New-Object Diagnostics.Process
        $p.StartInfo.FileName = "$env:SystemRoot\System32\Dism.exe"; $p.StartInfo.Arguments = '/Online /Cleanup-Image /CheckHealth'
        $p.StartInfo.UseShellExecute = $false; $p.StartInfo.RedirectStandardOutput = $true; $p.StartInfo.CreateNoWindow = $true
        [void]$p.Start(); $s['dism'] = $p
        $o = $p.StandardOutput.ReadToEnd(); $p.WaitForExit(); $o -replace '\s+', ' '
    }
    BgStart 'tz' { Get-CimInstance -Namespace root/wmi -ClassName MSAcpi_ThermalZoneTemperature -ErrorAction SilentlyContinue | ForEach-Object { [double]$_.CurrentTemperature } }
    BgStart 'events' {
        $since = (Get-Date).AddDays(-30)
        $b = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WER-SystemErrorReporting'; Id = 1001; StartTime = $since } -ErrorAction SilentlyContinue).Count
        $o = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; Id = 41; StartTime = $since } -ErrorAction SilentlyContinue).Count
        $a = @(Get-WinEvent -FilterHashtable @{ LogName = 'Application'; ProviderName = 'Application Error'; Id = 1000; StartTime = $since } -ErrorAction SilentlyContinue)
        $t = @($a | Group-Object { $_.Properties[0].Value } | Sort-Object Count -Descending | Select-Object -First 3 | ForEach-Object { "$($_.Name) ($($_.Count))" })
        [pscustomobject]@{ B = $b; O = $o; N = $a.Count; Top = ($t -join ', ') }
    }
    BgStart 'mp' {
        $m = Get-MpComputerStatus -ErrorAction SilentlyContinue
        $th = 0; if ($m -and $m.AntivirusEnabled) { $th = @(Get-MpThreatDetection -ErrorAction SilentlyContinue).Count }
        [pscustomobject]@{ Mp = $m; Th = $th; Av = @(Get-CimInstance -Namespace root/SecurityCenter2 -ClassName AntiVirusProduct -ErrorAction SilentlyContinue | ForEach-Object { $_.displayName }) }
    }
    # лишние приложения: список пакетов из реестра (мгновенно); Get-AppxPackage (медленный) — только если реестр не прочитался
    BgStart 'appx' {
        $pat = 'BingNews|BingWeather|Solitaire|CandyCrush|king\.com|Clipchamp|^MicrosoftTeams_|SkypeApp|GetHelp|Getstarted|FeedbackHub|OfficeHub'
        $rk = 'Registry::HKEY_CURRENT_USER\Software\Classes\Local Settings\Software\Microsoft\Windows\CurrentVersion\AppModel\Repository\Packages'
        if (Test-Path -LiteralPath $rk) { @(Get-ChildItem -LiteralPath $rk -ErrorAction SilentlyContinue | ForEach-Object { ($_.PSChildName -split '_')[0] + '_' } | Where-Object { $_ -match $pat } | Select-Object -Unique).Count }
        else { @(Get-AppxPackage -ErrorAction SilentlyContinue | Where-Object { ($_.Name + '_') -match $pat }).Count }
    }
    BgStart 'boot' {
        try {
            $ev = Get-WinEvent -FilterHashtable @{ LogName = 'Microsoft-Windows-Diagnostics-Performance/Operational'; Id = 100 } -MaxEvents 1 -ErrorAction Stop
            $bd = (([xml]$ev.ToXml()).Event.EventData.Data | Where-Object { $_.Name -eq 'BootDuration' }).'#text'
            if ($bd) { [math]::Round([int64]$bd / 1000) } else { 0 }
        } catch { 0 }
    }
    BgStart 'ide' { Get-CimInstance Win32_IDEController -ErrorAction SilentlyContinue | ForEach-Object { $_.Name } }
    # процессор: первый замер сейчас, второй — после быстрых проверок (вместо отдельных 5 секунд ожидания)
    $cpuSw = [Diagnostics.Stopwatch]::StartNew()
    $c1 = @{}; foreach ($p in Get-Process) { $c1[$p.Id] = $p.TotalProcessorTime.TotalSeconds }
    Info "Windows: $($os.Caption) $($os.Version)"
    Info "Процессор: $($cpu.Name.Trim())"

    Progress 1 15 'Память'
    # Память
    $ram = [math]::Round($cs.TotalPhysicalMemory / 1GB, 1)
    $mods = @(Get-CimInstance Win32_PhysicalMemory -ErrorAction SilentlyContinue)
    $inst = [math]::Round(($mods | Measure-Object Capacity -Sum).Sum / 1GB, 1)
    # Частота памяти: планки умеют больше, чем выставлено в BIOS? Только подсказка, сам BIOS не трогаю.
    $script:ramBios = ''
    try {
        $rated = [int](($mods | Where-Object { $_.Speed -gt 0 } | Measure-Object Speed -Minimum).Minimum)
        $conf = [int](($mods | Where-Object { $_.ConfiguredClockSpeed -gt 0 } | Measure-Object ConfiguredClockSpeed -Minimum).Minimum)
        if ($rated -gt 0 -and $rated -lt 800) { $rated *= 2 }; if ($conf -gt 0 -and $conf -lt 800) { $conf *= 2 }   # старые DDR3 отдают половину
        $target = $rated
        if ($cpu.Name -match 'Phenom II|Athlon II' -and $target -gt 1333) { $target = 1333 }   # эти процессоры надёжно держат до 1333
        if ($conf -gt 0 -and $target -ge $conf + 100) {
            Rep 2 "Память работает на $conf МГц, а может на $target. Это включается в BIOS: ПК станет немного быстрее."
            $script:ramBios = "DRAM Frequency (частота памяти) → $target"
            Fix 'bios' 'Ускорить плату: покажу, что переключить в BIOS' $true
        }
    } catch {}
    if (-not $inst) { $inst = $ram }
    $used = [math]::Round(100 - $os.FreePhysicalMemory * 100 / $os.TotalVisibleMemorySize)
    Info "Память: установлено $inst ГБ, Windows видит $ram ГБ"
    $bcd = (bcdedit /enum '{current}' 2>$null) -join "`n"
    $limit = $bcd -match '(?im)^\s*(truncatememory|removememory|numproc)\s'
    if ($limit) { Rep 3 'В msconfig стоит лимит памяти/ядер — Windows видит не всё.'; Fix 'ramlimit' 'Снять лимит памяти и процессоров (после перезагрузки)' $true }
    if ($inst - $ram -gt 0.7) {
        if ($os.OSArchitecture -match '32') { Rep 3 "Windows 32-бит: видит $ram из $inst ГБ. Нужна 64-бит." }
        elseif (-not $limit) { Rep 2 "Видно $ram из $inst ГБ. Вынь планки, протри ластиком, вставь." }
    }
    Rep 1 'Стоит больше, чем видно? Переставь планку, протри ластиком.'
    if ($ram -lt 6) { Rep 3 "Всего $ram ГБ памяти — мало. Докупить (см. Апгрейд)." }
    elseif ($ram -lt 8) { Rep 2 "Памяти $ram ГБ — маловато. Совет: докупить до 16 ГБ." }
    else { Rep 0 "Память: $ram ГБ" }
    if ($used -gt 85) { Rep 2 "Память занята на $used%." }

    Progress 2 15 'Диски'
    # Диски
    $sysHDDc = $false
    foreach ($x in @(BgGet 'disks' 25)) {
        if ($x -isnot [psobject] -or -not $x.D) { continue }
        $d = $x.D; $isSys = $x.Sys
        $nm = "Диск «$($d.FriendlyName)» ($($d.MediaType), {0:N0} ГБ)" -f ($d.Size / 1GB)
        $rc = $x.RC
        if ($d.HealthStatus -ne 'Healthy') { Rep 3 "$nm — диск умирает! Сохрани данные, замени." }
        elseif ($rc -and $rc.Wear -ge 80) { Rep 3 "$nm — изношен на $($rc.Wear)%. Пора менять." }
        elseif ($rc -and $rc.ReadErrorsUncorrected -gt 0) { Rep 3 "$nm — ошибки чтения. Сохрани данные, проверь Victoria." }
        else { $w = ''; if ($rc -and $rc.Wear) { $w = ", износ $($rc.Wear)%" }; Rep 0 "$nm — исправен$w" }
        if ($rc -and $rc.Temperature -ge 60) { Rep 2 "$nm — горячий: $($rc.Temperature)°C." }
        if ($isSys -and $d.MediaType -eq 'HDD') { $sysHDDc = $true }
        if ($isSys -and $d.MediaType -eq 'HDD') { Rep 3 'Windows на HDD — главная причина тормозов. Нужен SSD.'; Fix 'optimize' 'Дефрагментировать диски' $true }
    }
    $sv = New-Object IO.DriveInfo($env:SystemDrive)   # мгновенно, без WMI
    $freeGB = [math]::Round($sv.AvailableFreeSpace / 1GB, 1); $freePct = [math]::Round($sv.AvailableFreeSpace * 100 / $sv.TotalSize)
    if ($freeGB -lt 10 -or $freePct -lt 10) { Rep 3 "На $($env:SystemDrive) свободно $freeGB ГБ — мало."; Fix 'clean' 'Почистить временные файлы' $true; Fix 'updclean' 'Почистить старые обновления Windows' $true; Fix 'move' 'Перенести игры/программы на другой диск (меню «Диски»)' $false }
    elseif ($freePct -lt 20) { Rep 2 "На $($env:SystemDrive) свободно $freeGB ГБ — лучше освободить."; Fix 'clean' 'Почистить временные файлы' $true; Fix 'updclean' 'Почистить старые обновления Windows' $true }
    else { Rep 0 "Свободно на $($env:SystemDrive): $freeGB ГБ" }

    Progress 3 15 'Подкачка'
    # Подкачка
    if (-not $cs.AutomaticManagedPagefile -and -not (Get-CimInstance Win32_PageFileSetting -ErrorAction SilentlyContinue)) {
        Rep 2 'Файл подкачки выключен — из-за этого бывают вылеты игр и программ.'; Fix 'pagefile' 'Включить файл подкачки (автоматически)' $true
    }

    Progress 4 15 'Автозагрузка'
    # Автозагрузка
    $startN = $null; try { $startN = [int](Get-ActiveStartupCount) } catch {}   # реестр и папки автозагрузки, без WMI
    if ($startN -is [int]) {
        if ($startN -gt 10) { Rep 2 "В автозагрузке $startN программ — Windows долго включается."; }
        else { Rep 0 "Автозагрузка: $startN программ" }
    }

    Progress 5 15 'Что грузит процессор'
    # Что грузит процессор (первый замер был в начале проверки)
    $el = $cpuSw.Elapsed.TotalSeconds
    if ($el -lt 3) { Start-Sleep -Milliseconds ([int]((3 - $el) * 1000)); $el = $cpuSw.Elapsed.TotalSeconds }
    $cores = [Environment]::ProcessorCount; $heavy = @()
    foreach ($p in Get-Process) {
        if ($p.Id -eq 0 -or $p.Id -eq $PID -or $p.ProcessName -match '^(Idle|WmiPrvSE|Dism|DismHost)$' -or -not $c1.ContainsKey($p.Id)) { continue }
        $pct = [math]::Round(($p.TotalProcessorTime.TotalSeconds - $c1[$p.Id]) * 100 / ($el * $cores))
        if ($pct -ge 15) { $heavy += "$($p.ProcessName) ($pct%)" }
    }
    if ($heavy.Count) { Rep 2 ('Сильно грузят процессор: ' + ($heavy -join ', ') + '. Если это не нужная программа — проверь на вирусы/майнеры.') }
    $mem = Get-Process | Sort-Object WorkingSet64 -Descending | Select-Object -First 3 | ForEach-Object { "{0} ({1:N0} МБ)" -f $_.ProcessName, ($_.WorkingSet64 / 1MB) }
    Rep 1 ('Больше всего памяти едят: ' + ($mem -join ', '))

    Progress 6 15 'Драйверы'
    # Драйверы
    $bad = @(BgGet 'pnp' 20 | Where-Object { $_ -is [psobject] -and $_.Name })
    if ($bad.Count) { Rep 2 ("Устройств без драйвера или с ошибкой: $($bad.Count) (" + (($bad | Select-Object -First 3 | ForEach-Object { $_.Name }) -join '; ') + ')'); Fix 'drivers' 'Поставить недостающие драйверы (сам, с флешки)' $true }
    else { Rep 0 'Драйверы: все устройства работают' }

    Progress 7 15 'Обновления'
    # Обновления
    $wu = Get-Service wuauserv -ErrorAction SilentlyContinue
    if ($wu -and $wu.StartType -eq 'Disabled') { Rep 2 'Служба обновлений Windows выключена (кто-то отключил).'; Fix 'wuauserv' 'Включить службу обновлений обратно' $true }
    $last = @(BgGet 'hotfix' 20 | Where-Object { $_ -is [psobject] -and $_.InstalledOn })[0]
    if ($last -and $last.InstalledOn -lt (Get-Date).AddDays(-60)) { Rep 2 ("Обновления не ставились с {0:dd.MM.yyyy}." -f $last.InstalledOn); Fix 'update' 'Запустить обновления Windows (сам, в фоне)' $true }
    elseif ($last) { Rep 0 ("Последнее обновление: {0:dd.MM.yyyy}" -f $last.InstalledOn) }

    Progress 8 15 'Системные файлы'
    # Системные файлы (быстрая проверка)
    $ch = "$(@(BgGet 'dism' 30)[0])"
    if ($ch -eq 'TIMEOUT') { try { if ($sync['dism'] -and -not $sync['dism'].HasExited) { $sync['dism'].Kill() } } catch {} }
    if ($ch -eq 'TIMEOUT') { Rep 1 'Системные файлы проверяются слишком долго — пропустил. Починить можно в «Что исправлю».'; Fix 'sysfiles' 'Проверить и починить системные файлы (sfc + DISM, 15-30 минут)' $false }
    elseif ($ch -match 'repairable|подлежит восстановлению|можна відновити|не подлежит|не можна') { Rep 2 'Системные файлы Windows повреждены.'; Fix 'sysfiles' 'Починить системные файлы (sfc + DISM, 15-30 минут)' $true }
    else { Rep 0 'Системные файлы: повреждений не найдено' }

    Progress 9 15 'Вылеты и синие экраны'
    # Вылеты и синие экраны за 30 дней
    $evr = @(BgGet 'events' 20 | Where-Object { $_ -is [psobject] -and $null -ne $_.B })[0]
    $bsod = 0; $off = 0; $appsN = 0; $appsTop = ''
    if ($evr) { $bsod = $evr.B; $off = $evr.O; $appsN = $evr.N; $appsTop = $evr.Top }
    if ($bsod -gt 0) { Rep 3 "Синих экранов за месяц: $bsod. Проверь память и диск."; Fix 'drivers' 'Поставить недостающие драйверы (сам, с флешки)' $true }
    if ($off -gt 2) { Rep 2 "Внезапных выключений за месяц: $off (БП, перегрев, свет)." }
    if ($appsN -gt 5 -and $appsTop) { Rep 1 ('Программы вылетали: ' + $appsTop) }
    if ($evr -and $bsod -eq 0 -and $off -le 2) { Rep 0 'Синих экранов и аварийных выключений нет' }

    Progress 10 15 'Температура'
    # Температура (если материнская плата отдаёт)
    $tz = @(BgGet 'tz' 10 | Where-Object { $_ -is [double] -and $_ -gt 0 })
    if ($tz.Count) {
        $t = [math]::Round((($tz | Measure-Object -Maximum).Maximum / 10) - 273.15)
        if ($t -ge 85) { Rep 3 "$t°C — перегрев! Чистка и термопаста." }
        elseif ($t -ge 75) { Rep 2 "Температура около $t°C — горячо. Почисти от пыли." }
        elseif ($t -gt 0) { Rep 0 "Температура около $t°C" }
    } else { Rep 1 'Температура не видна. Шумит — почисти от пыли.' }

    Progress 11 15 'Защита от вирусов'
    # Защита от вирусов
    $mpr = @(BgGet 'mp' 25 | Where-Object { $_ -is [psobject] -and $_.PSObject.Properties['Th'] })[0]
    $mp = $null; $av = @(); $thN = 0
    if ($mpr) { $mp = $mpr.Mp; $av = @($mpr.Av | Where-Object { $_ }); $thN = $mpr.Th }
    if (-not $mpr) { Rep 1 'Антивирус не успел проверить.' }
    elseif ($mp -and $mp.AntivirusEnabled) {
        if ($thN) { Rep 3 "Защитник находил угрозы: $thN." }
        if ($mp.AntivirusSignatureAge -gt 7 -or $mp.QuickScanAge -gt 14) { Rep 2 "Базы антивируса старые ($($mp.AntivirusSignatureAge) дн.)."; Fix 'defender' 'Обновить базы и проверить на вирусы' $true }
        else { Rep 0 'Защитник Windows работает' }
    } elseif ($av.Count) { Rep 1 ('Стоит антивирус: ' + ($av -join ', ') + '. Проверь им ПК.') }
    else { Rep 3 'Антивирус не работает!'; Fix 'defender' 'Обновить базы и проверить на вирусы' $true }

    Progress 12 15 'Питание'
    # Питание
    $scheme = (powercfg /getactivescheme) -join ' '
    if ($scheme -match 'a1841308-3541-4fab-bc81-f71556f20b4a') { Rep 2 'Включена схема «Экономия энергии» — процессор работает медленно.'; Fix 'power' 'Включить нормальную схему питания' $true }
    elseif (-not $laptop -and $scheme -match '381b4222-f694-41f0-9685-ff5bb260df2e') { Rep 1 'Питание «Сбалансированное» — можно быстрее.'; Fix 'power' 'Включить схему «Высокая производительность»' $true }

    Progress 13 15 'Лишние программы'
    # Предустановленный мусор
    $light = Join-Path $PSScriptRoot 'Light-Tweaks.ps1'
    $junkN = @(BgGet 'appx' 20)[0]; if ($junkN -isnot [int]) { $junkN = 0 }
    if ($junkN -ge 3 -and (Test-Path $light)) { Rep 1 "Лишних предустановленных приложений и рекламы: $junkN."; Fix 'light' 'Убрать рекламу и лишние приложения' $true }

    # Настройки пользователя (обои, запись игр) меняю, только если Tunevo запущена от того же пользователя, что сидит за ПК
    $sameUser = $true; try { $su = Shell-User; if ($su -and $su -ne $env:USERNAME) { $sameUser = $false } } catch {}
    # Фоновая запись игр (Xbox Game Bar): на слабом процессоре отнимает кадры в играх
    $script:dvr = $null
    if ($sameUser -and [Environment]::OSVersion.Version.Major -ge 10) {
        $gc = Get-ItemProperty 'HKCU:\System\GameConfigStore' -ErrorAction SilentlyContinue
        $gd = Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\GameDVR' -ErrorAction SilentlyContinue
        if (($gc -and $gc.GameDVR_Enabled -ne 0) -or ($gd -and ($gd.AppCaptureEnabled -eq 1 -or $gd.HistoricalCaptureEnabled -eq 1))) {
            $script:dvr = [pscustomobject]@{ g = $(if ($gc) { $gc.GameDVR_Enabled } else { $null }); a = $(if ($gd) { $gd.AppCaptureEnabled } else { $null }); h = $(if ($gd) { $gd.HistoricalCaptureEnabled } else { $null }) }
            Rep 1 'Включена запись игр Xbox Game Bar — в играх чуть меньше кадров.'; Fix 'gamedvr' 'Выключить запись игр Xbox Game Bar (больше кадров в играх)' $true
        }
    }
    # TRIM для SSD
    $script:trimOld = $null
    $fq = (fsutil behavior query DisableDeleteNotify 2>$null) -join ' '
    if ($fq -match 'NTFS\s+DisableDeleteNotify\s*=\s*1') { $script:trimOld = 1; Rep 2 'TRIM для SSD выключен — SSD со временем медленнее.'; Fix 'trim' 'Включить TRIM для SSD' $true }
    # Обои: чёрный рабочий стол без картинки
    $script:wpOff = $false
    $ws = $null; try { $ws = Wallpaper-State } catch {}
    if ($sameUser -and $ws -and -not $ws.Has -and -not $ws.Policy -and (Default-Wallpaper)) {
        Rep 1 'На рабочем столе нет обоев.'; Fix 'wallpaper' 'Поставить стандартные обои Windows' $true
        if (-not $ws.Dark) { $script:wpOff = $true }   # человек сам выбрал цветной фон — галочку не ставлю
    }

    Progress 14 15 'Скорость включения'
    # Скорость включения
    $postS = 0; $bootS = @(BgGet 'boot' 15)[0]
    if ($bootS -isnot [ValueType]) { $bootS = 0 }
    $pwr = Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power' -ErrorAction SilentlyContinue
    if ($pwr -and $pwr.FwPOSTTime) { $postS = [math]::Round([int64]$pwr.FwPOSTTime / 1000) }
    if ($bootS -or $postS) {
        $pt = "$postS сек"; if (-not $postS) { $pt = 'не видно' }
        $bt = "Включение: плата (BIOS) $pt + Windows $bootS сек (по журналу Windows)."
        if ($postS -ge 7) { Rep 2 "$bt Плата думает долго, это можно ускорить в BIOS на 5-10 секунд." }
        else { Rep 1 $bt }
    }
    # Плата: на старых платах (без UEFI) Windows не видит время BIOS, а оно часто 10-15 сек
    if ($postS -ge 7 -or (-not $postS -and -not $laptop)) { Fix 'bios' 'Ускорить плату: покажу, что переключить в BIOS' $true }
    # SSD в режиме IDE — медленнее и дольше грузится. Готовим Windows к AHCI, чтобы после переключения в BIOS не было синего экрана.
    $script:ahciPrep = $false; $script:ahciOffer = $false
    $hdc = @(BgGet 'ide' 15 | Where-Object { $_ -is [string] -and $_ -ne 'TIMEOUT' })
    if (($hdc | Where-Object { $_ -match 'IDE|ATA' -and $_ -notmatch 'AHCI|RAID|NVM' }) -and -not ($hdc | Where-Object { $_ -match 'AHCI' })) {
        Rep 2 'Диски в режиме IDE — медленно. Нужен AHCI.'
        $script:ahciOffer = $true
    }
    $hibOff = ((Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Power' -ErrorAction SilentlyContinue).HibernateEnabled -eq 0)
    if (-not $pwr -or $pwr.HiberbootEnabled -ne 1 -or $hibOff) { Rep 2 'Быстрый запуск Windows выключен — включение дольше.'; Fix 'faststart' 'Включить быстрый запуск Windows' $true }
    $junkStart = @(Get-JunkStartup)
    if ($junkStart.Count) { Rep 2 ("Лишнее в автозагрузке: {0}." -f (($junkStart | ForEach-Object { $_.name }) -join ', ')); Fix 'startupapps' 'Убрать лишнее из автозагрузки' $true }
    $bm = (bcdedit /enum '{bootmgr}' 2>$null) -join "`n"
    $nLoaders = @((bcdedit /enum osloader 2>$null) | Where-Object { $_ -match '^identifier|^идентификатор|^Ідентифікатор' }).Count
    if ($bm -match '(?im)^\s*timeout\s+(\d+)' -and [int]$Matches[1] -gt 3 -and $nLoaders -gt 1) { $script:bmOld = [int]$Matches[1]; Rep 1 "При включении меню выбора системы ждёт $($script:bmOld) сек."; Fix 'bootmenu' 'Сократить ожидание меню выбора системы до 3 секунд' $true }

    # Слабый ПК
    if ($ram -lt 8 -or $sysHDDc -or $cores -le 2) { Fix 'visual' 'Выключить лишние анимации и эффекты (быстрее на слабом ПК)' $true }
    Fix 'clean' 'Почистить временные файлы' $true

    # Перезагрузка
    $up = (Get-Date) - $os.LastBootUpTime
    if ($up.TotalDays -gt 7) { Rep 1 ("Без перезагрузки {0:N0} дней." -f $up.TotalDays) }

    Progress 15 15 'Проверка закончена'
    try { if ($sync['dism'] -and -not $sync['dism'].HasExited) { $sync['dism'].Kill() } } catch {}   # только свой DISM, если ещё идёт
    try { [void]$pool.BeginClose($null, $null) } catch {}
    # ---- Отчёт ----
    $names = @{ 3 = 'КРИТИЧНО'; 2 = 'ВАЖНО'; 1 = 'СОВЕТ'; 0 = 'OK' }
    $colors = @{ 3 = 'Red'; 2 = 'Yellow'; 1 = 'Cyan'; 0 = 'Green' }
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add("ПРОВЕРКА ПК $(Get-Date -Format 'dd.MM.yyyy HH:mm')  ($env:COMPUTERNAME)")
    if ($env:MK_GUI -eq '1') { Section 'Что нашёл' } else { Write-Host ''; Write-Host '========== РЕЗУЛЬТАТ ==========' -ForegroundColor White }
    foreach ($r in ($found | Sort-Object L -Descending)) {
        if ($env:MK_GUI -eq '1') { MkSend 'RESULT' @("$($r.L)", $r.T); $lines.Add(("[{0}] {1}" -f $names[$r.L], $r.T)); continue }
        $ls = Wrap ("[{0}] {1}" -f $names[$r.L], $r.T) 3; Write-Host ('  ' + $ls[0]) -ForegroundColor $colors[$r.L]; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('     ' + $x) -ForegroundColor $colors[$r.L] }
        $lines.Add(("[{0}] {1}" -f $names[$r.L], $r.T))
    }
    RepAdd 'Проверка ПК' @($lines | Select-Object -Skip 1)
    Upgrade-PC -Short

    if ($env:MK_GUI -eq '1') {
        # окно: список с галочками, всё отмечено — сними, что не надо
        Section 'Что исправлю'
        for ($i = 0; $i -lt $fixes.Count; $i++) { $f = $fixes[$i]; $note = ''; $on = '1'; if ($f.Id -eq 'sysfiles') { $note = '15-30 минут' }; if ($f.Id -eq 'updclean') { $note = '10-30 минут' }; if ($f.Id -eq 'clean') { $note = 'только старше суток' }; if ($f.Id -eq 'light') { $note = 'удалённые приложения потом ставятся из Store'; $on = '0' }; if ($f.Id -eq 'wallpaper' -and $script:wpOff) { $on = '0' }; if ($f.Id -eq 'gamedvr') { $note = 'Win+G для записи видео не будет работать' }; MkSend 'FIX' @("$($i + 1)", $f.T, $note, $on) }
        $ans = Checklist 'Сними галочки с ненужного. Перед изменениями сделаю точку восстановления.'
        if ($ans -eq '0' -or -not $ans) { return }
    } else {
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
    }
    $sel = @()
    if (-not $ans -or $ans -imatch '^(все|всі|all|д|да)$') { $sel = @($fixes | Where-Object { $_.Id -ne 'light' -and -not ($_.Id -eq 'wallpaper' -and $script:wpOff) }) } else { foreach ($n in ($ans -split '[,\s]+' | Where-Object { $_ -match '^\d+$' })) { if ([int]$n -ge 1 -and [int]$n -le $fixes.Count) { $sel += $fixes[[int]$n - 1] } } }
    if (-not $sel.Count) { return }
    if ((Make-RestorePoint) -eq $false) { return }
    Ensure-Recovery | Out-Null
    Save-ZamerDo
    foreach ($f in $sel) {
        Say $f.T
        switch ($f.Id) {
            'clean' {
                Clean-Temp
                Info ("свободно на {0}: {1:N1} ГБ" -f $env:SystemDrive, ((Get-Volume -DriveLetter $env:SystemDrive[0]).SizeRemaining / 1GB))
            }
            'updclean' {
                Clean-Updates
                Info ("свободно на {0}: {1:N1} ГБ" -f $env:SystemDrive, ((Get-Volume -DriveLetter $env:SystemDrive[0]).SizeRemaining / 1GB))
            }
            'sysfiles' { Dism.exe /Online /Cleanup-Image /RestoreHealth; sfc.exe /scannow; Good 'проверка закончена' }
            'defender' { Update-MpSignature -ErrorAction SilentlyContinue; Start-MpScan -ScanType QuickScan -ErrorAction SilentlyContinue; $th = @(Get-MpThreatDetection -ErrorAction SilentlyContinue); if ($th.Count) { Bad "Найдено угроз: $($th.Count)" } else { Good 'угроз не найдено' } }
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
            'light' { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $light -Auto; Add-Undo ([pscustomobject]@{ type = 'light'; when = (Get-Date).ToString('s') }); Good 'лишнее убрано (отменить: пункт «Отменить исправления»)' }
            'startup' { Info 'Отключай ненужное. Драйверы и антивирус не трогай.'; Start-Process taskmgr.exe -ArgumentList '/0 /startup'; Read-Host 'Когда закончишь, нажми Enter' | Out-Null }
            'drivers' {
                $sdio = Get-ChildItem (Join-Path $PSScriptRoot 'SDIO') -Filter 'SDIO_x64*.exe' -ErrorAction SilentlyContinue | Select-Object -First 1
                if ($sdio) { Info 'Ставлю драйверы с флешки (5-15 мин)...'; Start-Process $sdio.FullName -WorkingDirectory $sdio.DirectoryName -ArgumentList '-license -expertmode -nostop -autoinstall -autoclose' -Wait; Good 'драйверы поставлены' }
                else { Info 'Драйверов на флешке нет — ищу через Центр обновлений Windows.'; try { Start-Process "$env:SystemRoot\System32\UsoClient.exe" -ArgumentList 'StartScan' -WindowStyle Hidden -ErrorAction Stop } catch {}; Good 'поиск драйверов запущен в фоне' }
            }
            'update' { try { Start-Process "$env:SystemRoot\System32\UsoClient.exe" -ArgumentList 'StartScan' -WindowStyle Hidden -ErrorAction Stop; Good 'обновления ищутся и ставятся в фоне' } catch { Start-Process 'ms-settings:windowsupdate'; Info 'Нажми «Проверить наличие обновлений».' } }
            'bios' { }
            'wallpaper' {
                $img = Default-Wallpaper
                if (-not $img) { Bad 'Стандартных обоев в этой Windows нет.' }
                else {
                    $dk = 'HKCU:\Control Panel\Desktop'; $o = Get-ItemProperty $dk -ErrorAction SilentlyContinue
                    Add-Undo ([pscustomobject]@{ type = 'wallpaper'; old = "$($o.Wallpaper)"; style = "$($o.WallpaperStyle)"; tile = "$($o.TileWallpaper)"; when = (Get-Date).ToString('s') })
                    Set-ItemProperty $dk -Name WallpaperStyle -Value '10'; Set-ItemProperty $dk -Name TileWallpaper -Value '0'
                    $okW = $false; try { $okW = Set-Wallpaper $img } catch {}
                    if ($okW) { Good 'обои поставлены' } else { Bad 'Windows не дала поменять обои (бывает на неактивированной Windows).' }
                }
            }
            'gamedvr' {
                $d = $script:dvr
                Add-Undo ([pscustomobject]@{ type = 'gamedvr'; g = $d.g; a = $d.a; h = $d.h; when = (Get-Date).ToString('s') })
                if (-not (Test-Path 'HKCU:\System\GameConfigStore')) { New-Item -Path 'HKCU:\System\GameConfigStore' -Force | Out-Null }
                Set-ItemProperty 'HKCU:\System\GameConfigStore' -Name GameDVR_Enabled -Value 0 -Type DWord
                $gk = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\GameDVR'
                if (-not (Test-Path $gk)) { New-Item -Path $gk -Force | Out-Null }
                Set-ItemProperty $gk -Name AppCaptureEnabled -Value 0 -Type DWord; Set-ItemProperty $gk -Name HistoricalCaptureEnabled -Value 0 -Type DWord
                Good 'запись игр выключена'
            }
            'trim' {
                Add-Undo ([pscustomobject]@{ type = 'trim'; old = 1; when = (Get-Date).ToString('s') })
                fsutil behavior set DisableDeleteNotify 0 2>$null | Out-Null
                Get-Volume -ErrorAction SilentlyContinue | Where-Object { $_.DriveLetter -and $_.DriveType -eq 'Fixed' } | ForEach-Object { Optimize-Volume -DriveLetter $_.DriveLetter -ReTrim -ErrorAction SilentlyContinue }
                Good 'TRIM включён'
            }
            'visual' {
                $vk = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\VisualEffects'
                if (-not (Test-Path $vk)) { New-Item -Path $vk -Force | Out-Null }
                $oldv = (Get-ItemProperty $vk -ErrorAction SilentlyContinue).VisualFXSetting; if ($null -eq $oldv) { $oldv = 0 }
                Add-Undo ([pscustomobject]@{ type = 'visual'; old = [int]$oldv; when = (Get-Date).ToString('s') })
                Set-ItemProperty $vk -Name VisualFXSetting -Value 2 -Type DWord
                Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name FontSmoothing -Value '2'
                Good 'эффекты выключены'
            }
            'ramlimit' {
                $vals = @{}
                foreach ($k in 'truncatememory', 'removememory', 'numproc') { if ($bcd -match "(?im)^\s*$k\s+(\S+)") { $vals[$k] = $Matches[1] } }
                Add-Undo ([pscustomobject]@{ type = 'bcd'; old = ($vals.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ';'; when = (Get-Date).ToString('s') })
                foreach ($k in $vals.Keys) { bcdedit /deletevalue '{current}' $k | Out-Null }
                Good 'лимит снят (после перезагрузки)'
            }
            'move' { Info 'Это в меню 3 «Диски».' }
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
                Good 'быстрый запуск включён'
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
    Info 'Что-то не так? Меню 5 «Вернуть как было».'
    if ($script:ahciOffer) {
        Write-Host ''
        Write-Host '   ОТДЕЛЬНО: режим AHCI — сильно ускоряет загрузку.' -ForegroundColor White
        Info 'Подготовлю Windows, в BIOS переключишь сам.'
        Info 'Синий экран? Верни в BIOS IDE — всё как было.'
        if (Ask '   Подготовить Windows к AHCI?') {
            $sk = 'HKLM:\SYSTEM\CurrentControlSet\Services\storahci'
            if (Test-Path $sk) {
                $oldSt = (Get-ItemProperty $sk -ErrorAction SilentlyContinue).Start
                Add-Undo ([pscustomobject]@{ type = 'ahci'; old = [int]$oldSt; when = (Get-Date).ToString('s') })
                Set-ItemProperty $sk -Name Start -Value 0 -Type DWord
                Remove-Item "$sk\StartOverride" -Recurse -Force -ErrorAction SilentlyContinue
                $script:ahciPrep = $true
                if (-not ($sel | Where-Object { $_.Id -eq 'bios' })) { $sel += [pscustomobject]@{ Id = 'bios'; T = ''; Auto = $true } }
                Good 'Windows готова к AHCI.'
            } else { Info 'драйвера AHCI нет в этой Windows — режим IDE не трогаю' }
        }
    }
    # Замер «после» сам запустится после перезагрузки (только смотрит, ничего не меняет)
    if (Test-Path "$kitDir\zamer-do.json") {
        if (Register-AfterCheck) { Info 'После перезагрузки сама проверит всё и покажет «было/стало».' }
    }
    if ($sel | Where-Object { $_.Id -eq 'bios' }) {
        Write-Host ''
        Write-Host '   В BIOS переключи (стрелками, Enter — выбрать):' -ForegroundColor White
        Write-Host '     1. Fast Boot (Быстрая загрузка) → Enabled' -ForegroundColor Yellow
        Write-Host '     2. Boot Option #1 → SSD, остальные → Disabled' -ForegroundColor Yellow
        Write-Host '     3. Network / PXE / LAN Boot → Disabled' -ForegroundColor Yellow
        if ($script:ramBios) { Write-Host ("     5. " + $script:ramBios + "   (не запустится — выключи и вынь батарейку платы на минуту, BIOS вернётся как было)") -ForegroundColor Yellow }
        if ($script:ahciPrep) { Write-Host '     4. Storage Configuration → SATA Mode → AHCI   (самое важное)' -ForegroundColor Yellow }
        Write-Host '     Потом F10 → Yes (сохранить и выйти).' -ForegroundColor Yellow
        if ($script:ahciPrep) { Write-Host '   Синий экран? Верни SATA Mode на IDE.' -ForegroundColor DarkGray }
        Write-Host '   Ненужный старый HDD отключи — плата ждёт его 2-5 сек.' -ForegroundColor DarkGray
        Write-Host '   Из Windows это не переключить.' -ForegroundColor DarkGray
        $uefi = ($env:firmware_type -eq 'UEFI')
        if (-not $uefi) { Write-Host '   После перезагрузки жми Del (или F2).' -ForegroundColor White }
        Write-Host ''
        $a = Read-Host '  Enter — перезагрузить в BIOS сейчас, 0 — потом'
        if ($a.Trim() -ne '0') {
            Finish-Run
            if ($uefi) { shutdown.exe /r /fw /t 3 2>$null; if ($LASTEXITCODE -ne 0) { shutdown.exe /r /t 3 } } else { shutdown.exe /r /t 3 }
            exit
        }
    }
    Write-Host ''
    $a = Read-Host '  Enter — перезагрузка, м — меню, 0 — выход'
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
# ---- Проверка флешки: всё ли нужное докачано ----
function Stick-Root {
    if ($PSScriptRoot -like 'C:\MasterKit*' -or ($env:TEMP -and $PSScriptRoot -like "$env:TEMP*")) { return $null }
    $r = Split-Path $PSScriptRoot -Parent
    if (-not $r -or -not (Test-Path (Join-Path $r 'MASTER'))) { return $null }
    if (-not (Test-Path (Join-Path $r 'MASTER\_owner.key'))) { return $null }   # только флешка мастера (с ключом)
    return $r
}
function Stick-Items {
    $root = Stick-Root; if (-not $root) { return ,@() }
    $iso = Join-Path $root 'ISO'; $m = Join-Path $root 'MASTER'
    $isoFiles = @(Get-ChildItem $iso -Recurse -File -ErrorAction SilentlyContinue | Where-Object { $_.FullName -notlike '*_Старое_можно_удалить*' })
    $res = @()
    $list = @(
        @{ n = 'Windows 11'; p = 'Windows11_*.iso'; min = 3GB; need = $true },
        @{ n = 'Windows 10 (для старых ПК)'; p = 'Windows10_*.iso'; min = 3GB; need = $false },
        @{ n = "Hiren's BootCD (ремонт, спасение файлов)"; p = 'HBCD_PE_x64.iso'; min = 1GB; need = $true },
        @{ n = 'Memtest86+ (проверка памяти)'; p = 'mt86plus_*.iso|Memtest86plus.iso'; min = 1MB; need = $true },
        @{ n = 'SystemRescue (TestDisk, GParted)'; p = 'systemrescue-*.iso'; min = 500MB; need = $true },
        @{ n = 'Rescuezilla (клон на новый SSD)'; p = 'rescuezilla-*.iso'; min = 500MB; need = $true }
    )
    foreach ($it in $list) {
        $pats = $it.p -split '\|'
        $f = @($isoFiles | Where-Object { $nm = $_.Name; @($pats | Where-Object { $nm -like $_ }).Count } | Sort-Object Length -Descending)
        $part = @($f | Where-Object { $_.Extension -eq '.part' })
        $full = @($f | Where-Object { $_.Extension -eq '.iso' -and $_.Length -ge $it.min })
        if ($full.Count) { $st = 'ok'; $info = ('{0:N1} ГБ' -f ($full[0].Length / 1GB)) }
        else {
            $part = @($isoFiles | Where-Object { $nm = $_.Name; $_.Extension -eq '.part' -and @($pats | Where-Object { $nm -like "$_.part" }).Count })
            if ($part.Count -or $f.Count) { $st = 'part'; $info = 'недокачан' } elseif ($it.need) { $st = 'miss'; $info = 'нет' } else { $st = 'opt'; $info = 'нет (не обязательно)' }
        }
        $res += [pscustomobject]@{ name = $it.n; state = $st; info = $info }
    }
    $sdio = @(Get-ChildItem (Join-Path $m 'SDIO') -Filter 'SDIO_x64*.exe' -File -ErrorAction SilentlyContinue | Where-Object { $_.Length -ge 500KB })
    if ($sdio.Count) { $res += [pscustomobject]@{ name = 'Драйверы: программа SDIO'; state = 'ok'; info = 'есть' } } else { $res += [pscustomobject]@{ name = 'Драйверы: программа SDIO'; state = 'miss'; info = 'нет' } }
    $packs = @(Get-ChildItem (Join-Path $m 'SDIO\drivers') -Filter '*.7z' -File -ErrorAction SilentlyContinue)
    if ($packs.Count) { $res += [pscustomobject]@{ name = 'Драйверы: паки для SDIO'; state = 'ok'; info = "$($packs.Count) шт." } } else { $res += [pscustomobject]@{ name = 'Драйверы: паки для SDIO'; state = 'opt'; info = 'нет (SDIO докачает у клиента)' } }
    $want = @(); try { $want = @(Get-Content (Join-Path $m 'programs.txt') -Encoding UTF8 -ErrorAction Stop | ForEach-Object { ($_ -split '#')[0].Trim() } | Where-Object { $_ }) } catch {}
    if ($want.Count) {
        $have = @($want | Where-Object { @(Get-ChildItem (Join-Path (Join-Path $m 'Soft') $_) -File -ErrorAction SilentlyContinue | Where-Object { $_.Extension -in '.exe', '.msi', '.msix', '.msixbundle', '.appx', '.appxbundle' -and $_.Length -gt 0 }).Count })
        $st = 'ok'; if ($have.Count -lt $want.Count) { $st = 'opt' }
        $res += [pscustomobject]@{ name = 'Программы без интернета'; state = $st; info = "$($have.Count) из $($want.Count)" }
    }
    return ,$res
}
function Stick-Quick {
    $items = @(Stick-Items); if (-not $items.Count) { return }
    $bad = @($items | Where-Object { $_.state -in 'miss', 'part' })
    if ($env:MK_GUI -eq '1') {
        if ($bad.Count) { Stick-Status 'warn' ("Флешка: не хватает {0}" -f $bad.Count) } else { Stick-Status 'ok' 'Флешка: всё на месте' }
    }
    if ($bad.Count) { Bad ('На флешке не хватает: ' + (($bad | ForEach-Object { ($_.name -replace ' \(.*$', '') }) -join ', ') + '. Пункт 9 — докачать.') }
}
function Check-Stick {
    Banner 'Флешка: всё ли скачано'
    $root = Stick-Root
    if (-not $root) {
        Bad 'Флешки мастера не вижу.'
        if (-not (Test-Path (Join-Path $PSScriptRoot '_owner.key'))) { Info 'Этот раздел работает только с флешкой мастера. Другие флешки программа не трогает.'; Pause-Key; return }
        Info 'Могу собрать флешку: Windows 10/11, драйверы, программы, спасательные диски. Нужен интернет и флешка 64–128 ГБ.'
        Info 'Новую флешку один раз сотру (спрошу номер флешки и слово ДА). Потом она больше не стирается.'
        $bs0 = Join-Path $PSScriptRoot 'Build-Stick.ps1'
        if ((Test-Path $bs0) -and (Ask 'Собрать флешку сейчас?')) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $bs0 }
        Pause-Key; return
    }
    Say "Смотрю флешку $root"
    $items = @(Stick-Items)
    foreach ($it in $items) {
        switch ($it.state) {
            'ok'   { Good "$($it.name) — $($it.info)" }
            'opt'  { Info "$($it.name) — $($it.info)" }
            default { Bad "$($it.name) — $($it.info)" }
        }
    }
    try { $vol = Get-Volume -DriveLetter $root[0] -ErrorAction Stop; if ($vol.FileSystem -eq 'FAT32') { Bad 'Флешка в FAT32: образ Windows больше 4 ГБ на неё не влезет. Нужна флешка с Ventoy (СОБРАТЬ_ФЛЕШКУ).' }; Info ('Свободно на флешке: {0:N1} ГБ' -f ($vol.SizeRemaining / 1GB)) } catch {}
    $bad = @($items | Where-Object { $_.state -in 'miss', 'part' })
    if ($env:MK_GUI -eq '1') { if ($bad.Count) { Stick-Status 'warn' ("Флешка: не хватает {0}" -f $bad.Count) } else { Stick-Status 'ok' 'Флешка: всё на месте' } }
    if ($bad.Count) { Bad ("Не хватает: {0}" -f $bad.Count) } else { Good 'Всё нужное на флешке есть.' }
    $free = 0.0; try { $free = (Get-Volume -DriveLetter $root[0] -ErrorAction Stop).SizeRemaining / 1GB } catch {}
    $bs = Join-Path $PSScriptRoot 'Build-Stick.ps1'
    if (-not (Test-Path $bs)) { Bad 'Нет файла Build-Stick.ps1 — докачать не получится. Открой Tunevo с интернетом, она докачает.'; Pause-Key; return }
    # примерный объём каждой части, ГБ (точный станет известен при скачивании)
    function Stick-Gb([string]$n) {
        switch -Wildcard ($n) { 'Windows 11*' { 6.5 } 'Windows 10*' { 5.8 } 'Hiren*' { 3.1 } 'Memtest*' { 0.1 } 'SystemRescue*' { 1.2 } 'Rescuezilla*' { 1.4 } '*SDIO' { 0.1 } 'Программы*' { 1.5 } default { 0.1 } }
    }
    $missGb = 0.0; foreach ($it in $bad) { $missGb += Stick-Gb $it.name }
    $have = @($items | Where-Object { $_.state -eq 'ok' -and $_.name -notlike '*паки*' })
    $allGb = 0.0; foreach ($it in $have) { $allGb += Stick-Gb $it.name }
    Section 'Что сделать с флешкой'
    if ($bad.Count) { Item '1' 'Докачать недостающее' 'Green' ("{0} шт., около {1:N1} ГБ. Уже скачанное не трогаю" -f $bad.Count, $missGb) }
    Item '2' 'Обновить всё' 'Cyan' 'Проверю новые версии Windows и программ, заменю старые. Старое убираю, только когда новое скачано и проверено'
    Item '0' 'Назад' 'DarkGray'
    $c = Choose 'Что сделать?'
    if ($c -ne '2' -and -not ($c -eq '1' -and $bad.Count)) { return }
    $refresh = ($c -eq '2')
    Clear-Host
    Banner $(if ($refresh) { 'Обновить всё' } else { 'Докачать недостающее' })
    Section 'Что будет скачано'
    $sum = 0.0
    foreach ($it in $bad) { $g = Stick-Gb $it.name; $sum += $g; Info ("{0} — около {1:N1} ГБ" -f ($it.name -replace ' \(.*$', ''), $g) }
    if ($refresh) {
        foreach ($it in $have) { Info ("{0} — только если вышла новая версия (до {1:N1} ГБ)" -f ($it.name -replace ' \(.*$', ''), (Stick-Gb $it.name)) }
        Info 'Программы для установки без интернета — обновлю до последних версий'
    }
    if ($refresh) { Info ("Всего: от {0:N1} до {1:N1} ГБ — зависит от того, что обновилось." -f $sum, ($sum + $allGb)) } else { Info ("Всего: около {0:N1} ГБ." -f $sum) }
    Info ("Свободно на флешке: {0:N1} ГБ." -f $free)
    if ($sum -gt $free) { Bad 'Места может не хватить. Что не влезет — пропущу и скажу в конце.' }
    Good 'Флешка не стирается. Твои файлы и Ventoy не трогаю.'
    Info 'Старые версии не удаляю: переложу в «_Старое_можно_удалить», удалишь сам, когда нужно место.'
    Info 'Если связь оборвётся — нажми ещё раз, продолжит с того же места.'
    if (Ask 'Начать? Нужен интернет.') {
        $args2 = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $bs, '-Target', $root)
        if ($refresh) { $args2 += '-Refresh' }
        & powershell.exe @args2
        Check-Stick; return
    }
}
function Hardware-Info {
    Banner 'Что внутри ПК'
    Info 'Смотрю, ничего не меняю...'
    $out = New-Object System.Collections.Generic.List[string]
    function Head([string]$t) { Section $t; $out.Add(''); $out.Add("== $t ==") }
    function Row([string]$l, [string]$v, [string]$c = 'White') {
        $dots = [math]::Max(2, 22 - $l.Length)
        Write-Host ('     ' + $l + ' ') -ForegroundColor Gray -NoNewline; Write-Host ([string][char]0x00B7 * $dots) -ForegroundColor DarkGray -NoNewline
        $pad = 7 + $l.Length + $dots; $ls = Wrap $v $pad; Write-Host (' ' + $ls[0]) -ForegroundColor $c
        foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ((' ' * $pad) + $x) -ForegroundColor $c }
        $out.Add(('{0}: {1}' -f $l, $v))
    }
    function Note([string]$t, [string]$c = 'Cyan') { $ls = Wrap $t 9; Write-Host ('       ' + [char]0x25BA + ' ' + $ls[0]) -ForegroundColor $c; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('         ' + $x) -ForegroundColor $c }; $out.Add('  > ' + $t) }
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
        if ("$($os.OSArchitecture)" -match '32') { Note 'Windows 32-бит: больше 3.5 ГБ не видит.' 'Yellow' }
        else { Note 'Часть памяти не видна: протри планки, поменяй слоты.' 'Yellow' }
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
        if ($base -eq 'DDR3') { Note 'Бери DDR3 1.5 V (не DDR3L).' 'DarkGray' }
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
        if ($c -eq 'Red') { Note 'Нет драйвера видеокарты.' 'Yellow' }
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
    if (@($smart.Values | Where-Object { $_ }).Count) { Note 'Диск скоро откажет! Сохрани данные.' 'Red'; $anyBad = $true }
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
    Good 'Добавлено в отчёт мастеру.'
    Write-Host '   ' -NoNewline; Write-Host ' Enter ' -BackgroundColor DarkBlue -ForegroundColor White -NoNewline; Write-Host '  в меню    ' -ForegroundColor DarkGray -NoNewline
    Write-Host ' 2 ' -BackgroundColor DarkCyan -ForegroundColor White -NoNewline; Write-Host '  что докупить (апгрейд): ' -ForegroundColor DarkGray -NoNewline
    $a = "$(Read-Host)".Trim()
    if ($a -eq '2') { Upgrade-PC }
}
function Upgrade-PC([switch]$Short) {
    if (-not $Short) { Banner 'Апгрейд' }
    Write-Host ''; Write-Host '========== АПГРЕЙД: ЧТО ЗА ПК И ЧТО ДОКУПИТЬ ==========' -ForegroundColor White
    $out = New-Object System.Collections.Generic.List[string]
    function Line([string]$t, [string]$c = 'Gray') { $ls = Wrap $t 5; Write-Host ('   ' + $ls[0]) -ForegroundColor $c; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('      ' + $x) -ForegroundColor $c }; $out.Add($t) }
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
    if ($tb -match '^DDR\d$') { Line ("   Подходит только {0} {1}, другие не встанут." -f $tb, ("$form" -split ' ')[0]) 'Cyan' }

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
    Line 'Блок питания: смотри ватты на наклейке.'

    # Windows 11
    $tpm = Get-Tpm -ErrorAction SilentlyContinue
    $tpmOk = $tpm -and $tpm.TpmPresent
    $sb = $false; try { $sb = Confirm-SecureBootUEFI -ErrorAction Stop } catch {}
    $w11 = 'нет TPM (с флешки можно в обход)'
    if ($tpmOk) { $w11 = 'есть TPM — Windows 11 подходит' }
    Line "Windows 11: $w11"

    # ---- Советы ----
    Write-Host ''; Write-Host '   ЧТО МОЖНО УЛУЧШИТЬ (сверху — самое полезное):' -ForegroundColor White; $out.Add(''); $out.Add('ЧТО МОЖНО УЛУЧШИТЬ:')
    $old = ($cpu.NumberOfLogicalProcessors -lt 4) -or ($biosYear -gt 0 -and $biosYear -lt 2013) -or ($type -in 'DDR', 'DDR2')
    $n = 0
    $script:buyList = New-Object System.Collections.Generic.List[string]
    function Tip([string]$worth, [string]$t, [string]$buy = '') { if ($buy -and -not $script:buyList.Contains($buy)) { $script:buyList.Add($buy) }; $script:tipN++; $c = 'Green'; if ($worth -eq 'средний') { $c = 'Yellow' } elseif ($worth -eq 'маленький') { $c = 'DarkGray' }; $ls = Wrap ("{0}. {1}" -f $script:tipN, $t) 5; Write-Host ('   ' + $ls[0]) -ForegroundColor $c; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('      ' + $x) -ForegroundColor $c }; $out.Add(("{0}. [смысл: {1}] {2}" -f $script:tipN, $worth, $t)) }
    $script:tipN = 0
    if ($sysHDD) {
        if ($laptop) { Tip 'большой' 'SSD 2.5" 256-512 ГБ вместо HDD. Windows в 3-5 раз быстрее.' 'ssd_sata' }
        else { Tip 'большой' 'SSD SATA 256-512 ГБ под Windows. В 3-5 раз быстрее.' 'ssd_sata' }
    }
    $ramKey = ''; if ($type -eq 'DDR3' -and $form -like 'DIMM*') { $ramKey = 'ram_ddr3_8' } elseif ($type -eq 'DDR4' -and $form -like 'DIMM*') { $ramKey = 'ram_ddr4_8' }
    if ($totalGB -lt 8) {
        $free = $slots - $sticks.Count
        $what = "$type $form"
        if ($free -gt 0) { Tip 'большой' ("Докупить {1} 8 ГБ {2} МГц (слотов свободно {0}). Будет {3} ГБ." -f $free, $what, $speed, ($totalGB + 8)) $ramKey }
        elseif ($slots -gt 0) {
            $sizes = @($sticks | ForEach-Object { [math]::Round($_.Capacity / 1GB) } | Sort-Object)
            $small = $sizes[0]; $big = $sizes[-1]
            if ($small -lt $big) { Tip 'большой' ("Заменить планку {0} ГБ на {1} ГБ ({2} {3} МГц). Будет {4} ГБ." -f $small, $big, $what, $speed, ($big * $sizes.Count)) $(if ($type -eq 'DDR3' -and $big -eq 4) { 'ram_ddr3_4' } else { $ramKey }) }
            else { Tip 'большой' ("Заменить планки на {0} по 8 ГБ (если плата держит)." -f $what) }
        }
        else { Tip 'большой' "Памяти мало ($totalGB ГБ, $what)." }
    } elseif ($totalGB -lt 16 -and -not $old) {
        if ($sticks.Count -eq 1 -and $slots -ge 2) { Tip 'средний' ("Вторая планка {0} {1} ГБ {2} МГц: {3} ГБ, +10-20% в играх." -f $type, [math]::Round($sticks[0].Capacity / 1GB), $speed, ($totalGB * 2)) }
        else { Tip 'средний' ("До 16 ГБ памяти ({0}) — для игр." -f $type, $form) }
    }
    if ($sticks.Count -eq 1 -and $slots -ge 2 -and $totalGB -ge 16) { Tip 'средний' 'Вторая такая же планка: +10-20% в играх.' }
    if (-not $laptop -and -not $discrete) {
        if ($old) { Tip 'маленький' 'Видеокарты нет, ПК старый — выгоднее копить на новый.' }
        else { Tip 'средний' 'Для игр нужна видеокарта (PCI-E x16, БП от 450 W).' }
    }
    $weakGpu = @($gpus | Where-Object { $_.Name -match 'HD ?(5[0-6]\d0|6[0-5]\d0|7[0-5]\d0|8[0-5]\d0)|R5 2[0-4]\d|GT ?(2[0-4]0|4[0-4]0|5[0-2]0|6[0-3]0|7[0-3]0|10[0-3]0)|GeForce 210|Quadro (NVS|K[0-6]00)' })
    if (-not $laptop -and $discrete -and $weakGpu.Count) {
        $gn = $weakGpu[0].Name.Trim()
        Tip 'средний' ("{0} — слабая. Б/у GTX 1050 Ti 4 ГБ: в разы быстрее, без доп. питания. {1}" -f $gn, $(if ($old) { '' } else { '' })) 'gpu_1050ti'
    }
    if ($laptop) { Tip 'маленький' 'Ноутбук: SSD, память, чистка и термопаста.' }
    elseif ($old -and $cpu.NumberOfCores -le 2 -and $cpu.Name -match 'Phenom|Athlon|Sempron') { Tip 'средний' 'Б/у AMD FX-6300 (95 W): в 2-3 раза лучше. Не ставь 125 W.' 'cpu_fx6300' }
    elseif ($old) { Tip 'маленький' 'Процессор менять нет смысла. SSD и память помогут.' }
    else { Tip 'средний' ("Процессор — только под сокет {2} (список на сайте {0} {1})." -f $mb.Manufacturer, $mb.Product, $cpu.SocketDesignation) }
    if (-not $sysHDD -and $totalGB -ge 16 -and $discrete) { Tip 'маленький' 'Железо хорошее. Тормозит — чисти Windows и пыль.' }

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
        if ($sum -gt 0) { $l = "   Всё вместе — от $sum грн (б/у)."; Write-Host $l -ForegroundColor Green; $out.Add($l.Trim()) }
    }
    RepAdd 'Апгрейд' $out
    Write-Host ''; Info 'Добавлено в отчёт мастеру (с ссылками на магазины).'
    if ($Short) { return }
    if ($links.Count) {
        $a = Read-Host '  Enter — цены в Hotline и OLX, 0 — дальше'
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
    Info 'Букву C: менять нельзя.'
    Bad 'Программы на диске могут перестать запускаться.'
    $vols = Show-Volumes
    $old = (Read-Host 'Какой диск (буква)').Trim().TrimEnd(':').ToUpper()
    if (-not $old) { return }
    $v = $vols | Where-Object { $_.L -eq $old }
    if (-not $v) { Bad 'Нет такого диска.'; Pause-Key; return }
    if ("${old}:" -eq $env:SystemDrive) { Bad 'Это диск с Windows, его букву менять нельзя.'; Pause-Key; return }
    if ($v.Disk -eq $script:stickDisk) { Bad 'Это флешка мастера — её букву не трогаю, иначе программа потеряет себя.'; Pause-Key; return }
    $used = @(Get-PSDrive -PSProvider FileSystem | ForEach-Object { $_.Name.ToUpper() })
    $freeL = @([char[]](68..90) | ForEach-Object { "$_" } | Where-Object { $used -notcontains $_ })
    Info ('Свободные буквы: ' + ($freeL -join ' '))
    $new = (Read-Host 'Новая буква').Trim().TrimEnd(':').ToUpper()
    if ($freeL -notcontains $new) { Bad 'Эта буква занята или не подходит.'; Pause-Key; return }
    if (-not (Ask "Сменить ${old}: на ${new}:?")) { return }
    try {
        Set-Partition -DriveLetter $old -NewDriveLetter $new -ErrorAction Stop
        Add-Undo ([pscustomobject]@{ type = 'letter'; old = $old; new = $new; when = (Get-Date).ToString('s') })
        Good "готово: теперь это ${new}:"
    } catch { Bad "Не получилось: $($_.Exception.Message)" }
    Pause-Key
}
function Resize-Disk {
    Say 'Изменить размер диска (раздела)'
    Info 'Уменьшить — освободит место под новый диск.'
    Info 'Увеличить — только если свободное место сразу за ним.'
    Bad 'Важные файлы лучше сначала скопировать.'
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
            if ($p.DiskNumber -eq $script:stickDisk) { Bad 'Это флешка мастера — её разделы не трогаю.'; Pause-Key; return }
            $bl = Get-BitLockerVolume -MountPoint "${l}:" -ErrorAction SilentlyContinue
            if ($bl -and $bl.ProtectionStatus -eq 'On') { Bad 'Диск зашифрован BitLocker. Сначала приостанови защиту.'; Pause-Key; return }
            $sz = Get-PartitionSupportedSize -DriveLetter $l
            $minGB = [math]::Ceiling($sz.SizeMin / 1GB + 1); $maxGB = [math]::Floor($sz.SizeMax / 1GB); $curGB = [math]::Round($p.Size / 1GB, 1)
            Info "Сейчас: $curGB ГБ. Можно от $minGB до $maxGB ГБ."
            if ($maxGB -le $curGB -and $minGB -ge $curGB) { Bad 'Размер этого раздела сейчас менять нельзя.'; Pause-Key; return }
            $want = (Read-Host 'Новый размер в ГБ').Trim() -replace ',', '.'
            $w = 0.0; if (-not [double]::TryParse($want, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$w)) { Bad 'Нужно число.'; Pause-Key; return }
            if ($w -lt $minGB -or $w -gt $maxGB) { Bad "Нужно от $minGB до $maxGB."; Pause-Key; return }
            if ("${l}:" -eq $env:SystemDrive -and $w -lt $curGB -and ($w - ($curGB - (Get-Volume -DriveLetter $l).SizeRemaining / 1GB)) -lt 20) { Bad 'На C: оставь хотя бы 20 ГБ.'; Pause-Key; return }
            if (-not (Ask "Изменить размер ${l}: с $curGB ГБ на $w ГБ?")) { return }
            if ((Make-RestorePoint) -eq $false) { return }
            try { Resize-Partition -DriveLetter $l -Size ([int64]($w * 1GB)) -ErrorAction Stop; Good "готово: ${l}: теперь $w ГБ" }
            catch { Bad "Не получилось: $($_.Exception.Message)"; Info 'Ничего не изменено. Попробуй вариант 3.' }
            if ($w -lt $curGB) { Info 'Место свободно. Новый диск — вариант 2.' }
        }
        '2' {
            $d = @(Get-Disk | Where-Object { $_.LargestFreeExtent -gt 1GB -and $_.Number -ne $script:stickDisk -and $_.BusType -ne 'USB' })
            if (-not $d.Count) { Bad 'Свободного места нет. Сначала вариант 1.'; Pause-Key; return }
            foreach ($x in $d) { Info ("диск №{0} {1}: свободно {2:N1} ГБ" -f $x.Number, $x.FriendlyName, ($x.LargestFreeExtent / 1GB)) }
            $num = (Read-Host 'Номер диска').Trim()
            $disk = $d | Where-Object { "$($_.Number)" -eq $num }
            if (-not $disk) { Bad 'Нет такого.'; Pause-Key; return }
            $label = (Read-Host 'Название нового диска (например Игры)').Trim(); if (-not $label) { $label = 'Новый' }
            Info 'Новый диск — только на пустом месте.'
            if (-not @(Get-Partition -DiskNumber $disk.Number -ErrorAction SilentlyContinue | Where-Object { $_.Type -in 'Basic', 'IFS' }).Count) {
                Bad 'На этом диске сейчас нет ни одного раздела. Если на нём раньше были файлы (диск «пропал»), НЕ создавай новый — так их уже не вернуть.'
                Info 'Сначала попробуй вернуть раздел: SystemRescue на флешке → TestDisk.'
                if (-not (Ask 'Файлов там точно не было, диск новый?')) { return }
            }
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
        if ($v -and $v.DriveType -eq 'Fixed' -and $dk -and $dk.BusType -ne 'USB' -and $_.DiskNumber -ne $script:stickDisk) {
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
function Shell-User {
    $p = Get-CimInstance Win32_Process -Filter "Name='explorer.exe'" -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $p) { return '' }
    try { return "$((Invoke-CimMethod -InputObject $p -MethodName GetOwner -ErrorAction Stop).User)" } catch { return '' }
}
function Restart-Shell {
    try { if (-not ('MK.Shell' -as [type])) { Add-Type -Namespace MK -Name Shell -MemberDefinition '[DllImport("shell32.dll")] public static extern void SHChangeNotify(int e, uint f, IntPtr a, IntPtr b);' -ErrorAction Stop } } catch {}
    Stop-Process -Name explorer -Force -ErrorAction SilentlyContinue
    $ok = $false
    for ($i = 0; $i -lt 16; $i++) { Start-Sleep -Milliseconds 500; if (Get-Process explorer -ErrorAction SilentlyContinue) { $ok = $true; break } }
    if (-not $ok) {
        # Windows сама не подняла Проводник — запускаю от обычного пользователя, не от админа
        cmd /c "schtasks /create /tn MK_Explorer /tr `"$env:WINDIR\explorer.exe`" /sc once /st 00:00 /rl limited /f >nul 2>&1 & schtasks /run /tn MK_Explorer >nul 2>&1"
        Start-Sleep -Seconds 3
        cmd /c "schtasks /delete /tn MK_Explorer /f >nul 2>&1"
        if (-not (Get-Process explorer -ErrorAction SilentlyContinue)) { Start-Process "$env:WINDIR\explorer.exe" }
    }
    Start-Sleep -Seconds 2
    try { [MK.Shell]::SHChangeNotify(0x08000000, 0x1000, [IntPtr]::Zero, [IntPtr]::Zero) } catch {}
}
function Desk-Count([string]$p) {
    if (-not $p -or -not (Test-Path -LiteralPath $p)) { return -1 }
    return @(Get-ChildItem -LiteralPath $p -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -ne 'desktop.ini' }).Count
}
function Fix-Desktop([switch]$Quiet) {
    $usf = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders'
    $sf = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Shell Folders'
    $raw = (Get-Item $usf).GetValue('Desktop', $null, 'DoNotExpandEnvironmentNames')
    $cur = [Environment]::ExpandEnvironmentVariables("$raw")
    $cands = @($cur)
    foreach ($v in @(Get-Volume -ErrorAction SilentlyContinue | Where-Object { $_.DriveLetter -and $_.DriveType -eq 'Fixed' })) { $cands += "$($v.DriveLetter):\Мои файлы\Рабочий стол" }
    $cands += "$env:USERPROFILE\Desktop", "$env:USERPROFILE\Desktop.backup_master"
    $best = $cur; $bestN = Desk-Count $cur
    foreach ($c in $cands) { $n = Desk-Count $c; if ($n -gt $bestN) { $best = $c; $bestN = $n } }
    if ($Quiet -and ($best -eq $cur -or (Desk-Count $cur) -gt 0)) { return }
    if ($bestN -lt 0) { Bad 'Не нашёл папку Рабочего стола.'; return }
    if ($best -ne $cur) {
        if ($best -like '*.backup_master') {
            $orig = "$env:USERPROFILE\Desktop"
            if ((Desk-Count $orig) -le 0) {
                if (Test-Path -LiteralPath $orig) { Rename-Item -LiteralPath $orig -NewName ('Desktop.empty_' + (Get-Date -Format 'HHmmss')) -ErrorAction SilentlyContinue }
                if (-not (Test-Path -LiteralPath $orig)) { try { Rename-Item -LiteralPath $best -NewName 'Desktop' -ErrorAction Stop; $best = $orig } catch {} }
            }
        }
        foreach ($nm in @('Desktop', '{754AC886-DF64-4CBA-86B5-F7FBF4FBCEF5}')) {
            if ($null -ne (Get-Item $usf).GetValue($nm, $null) -or $nm -eq 'Desktop') { Set-ItemProperty $usf -Name $nm -Value $best -Type ExpandString; Set-ItemProperty $sf -Name $nm -Value $best -ErrorAction SilentlyContinue }
        }
    }
    Restart-Shell
    Good ("Рабочий стол: {0} ({1} шт.)" -f $best, $bestN)
}
function Disk-Tidy {
    Banner 'Порядок в дисках'
    $sysL = $env:SystemDrive.Substring(0, 1)
    $vols = Get-FixedVols
    $sysDisk = ($vols | Where-Object { $_.L -eq $sysL }).Disk
    # 1. служебный раздел с буквой
    $sysNames = '$RECYCLE.BIN', 'System Volume Information', 'Recovery', 'EFI', 'Boot', 'bootmgr', 'BOOTNXT', 'BOOTSECT.BAK', 'boot.sdi'
    $resv = @($vols | Where-Object { $_.L -ne $sysL -and ($_.Label -match 'Зарезерв|System Reserved|Резерв|Восстанов|Recovery' -or ($_.Size -lt 1.5GB -and -not @(Get-ChildItem -LiteralPath "$($_.L):\" -Force -ErrorAction SilentlyContinue | Where-Object { $sysNames -notcontains $_.Name }).Count)) })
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
    foreach ($r in $resv) { $n++; Info ("{0}. Убрать букву {1}: у служебного раздела." -f $n, $r.L, $r.Label) }
    $userTarget = $dTarget
    if ($userTarget) { $n++; Info ("{0}. Рабочий стол, Документы, Загрузки — на {1}:" -f $n, $(if ($toD) { 'D' } else { $userTarget })) }
    if ($toD) { $n++; Info ("{0}. [спрошу отдельно] Диску {1}: «{2}» дать букву D:." -f $n, $toD.L, $toD.Label) }
    if ($merge) { $n++; Info ("{0}. [спрошу] Пустой {1}: присоединить к {3}:" -f $n, $merge.X.L, ($merge.X.Used / 1GB), $merge.Y.L) }
    foreach ($o in $lonely) { Info ("   {0}: почти пустой, но присоединить нельзя." -f $o.L) }
    if (-not $n) { Good 'Диски уже в порядке, менять нечего.'; Pause-Key; return }
    Info 'C: и флешку не трогаю. Вернуть — меню 5.'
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
        if ($pg) { Bad "На $($toD.L): есть программы — ярлыки могут сломаться (откат: меню 5)." }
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
        $su = Shell-User
        if ($su -and $su -ne $env:USERNAME) { Bad "Программа запущена от «$env:USERNAME», а на экране «$su». Папки не трогаю."; $defs = @() }
        $moved = @()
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
                if ($b.Count -lt $st.Count -or $b.Sum -lt $st.Sum) { Bad "$($d.title): копия не совпала, оставил как было"; continue }
                foreach ($nm in $d.names) { if ($null -ne (Get-Item $usf).GetValue($nm, $null) -or $nm -eq $d.names[0]) { Set-ItemProperty $usf -Name $nm -Value $dst -Type ExpandString; Set-ItemProperty $sf -Name $nm -Value $dst -ErrorAction SilentlyContinue } }
                $moved += [pscustomobject]@{ d = $d; raw = "$raw"; src = $src; dst = $dst; n = $b.Count }
                $free -= $st.Sum
            }
        } finally {
            # сначала Проводник перечитывает новые места, только потом старые папки переименовываются
            if ($moved.Count) { Restart-Shell }
        }
        foreach ($m in $moved) {
            $bak = "$($m.src).backup_master"
            if (-not (Test-Path -LiteralPath $bak)) { try { Rename-Item -LiteralPath $m.src -NewName (Split-Path $bak -Leaf) -ErrorAction Stop } catch { $bak = '' } } else { $bak = '' }
            Add-Undo ([pscustomobject]@{ type = 'shellfolder'; title = $m.d.title; names = $m.d.names; oldRaw = $m.raw; oldPath = $m.src; new = $m.dst; bak = $bak; when = (Get-Date).ToString('s') })
            Good ("{0} → {1} ({2} файлов, проверено)" -f $m.d.title, $m.dst, $m.n)
        }
        if ($moved.Count) {
            $dn = Desk-Count ([Environment]::GetFolderPath('Desktop'))
            if ($dn -ge 0) { Info "На Рабочем столе: $dn шт. — всё на месте, как было." }
            Info 'Старые папки на C: — копии «backup_master». Проверь и удали.'
        }
    }
    # 4 присоединить почти пустой раздел
    if ($merge) {
        $x = $merge.X; $y = $merge.Y
        Write-Host ''
        Info ("{0}: ({1:N1} ГБ) → в {2}:\С_диска_{0}, потом место к {2}:." -f $x.L, ($x.Used / 1GB), $y.L)
        $pg = Has-Programs $x.L
        if ($pg) { Bad "На $($x.L): программы — их придётся переустановить." }
        Bad "Удаление раздела не отменить. Файлы сначала копирую."
        $xv = Get-Volume -DriveLetter $x.L -ErrorAction SilentlyContinue
        $xbl = Get-BitLockerVolume -MountPoint "$($x.L):" -ErrorAction SilentlyContinue
        if (-not $xv -or $xv.FileSystem -notin 'NTFS', 'FAT32', 'exFAT', 'FAT', 'ReFS' -or ($xbl -and $xbl.LockStatus -eq 'Locked')) {
            Bad "$($x.L): не читается (зашифрован или повреждён). Его не трогаю."
        } elseif (Ask ("   Перенести файлы и присоединить {0}: к {1}:?" -f $x.L, $y.L)) {
            $dst = "$($y.L):\С_диска_$($x.L)"
            New-Item -ItemType Directory -Force -Path $dst | Out-Null
            robocopy "$($x.L):\" "$dst" /E /COPY:DAT /DCOPY:DAT /XJ /R:1 /W:1 /XD '$RECYCLE.BIN' 'System Volume Information' /NFL /NDL /NP /NJH /NJS | Out-Null
            $rc = $LASTEXITCODE
            $gciErr = $null
            $a1 = Get-ChildItem -LiteralPath "$($x.L):\" -Recurse -Force -File -ErrorAction SilentlyContinue -ErrorVariable gciErr | Where-Object { $_.FullName -notmatch '\\(\$RECYCLE\.BIN|System Volume Information)\\' } | Measure-Object Length -Sum
            $b1 = Get-ChildItem -LiteralPath $dst -Recurse -Force -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum
            $denied = @($gciErr | Where-Object { "$($_.TargetObject)" -notmatch '\\(\$RECYCLE\.BIN|System Volume Information)' })
            if ($rc -ge 8 -or $denied.Count -or $b1.Count -lt $a1.Count -or $b1.Sum -lt $a1.Sum) { Bad "Копия не совпала или часть файлов не прочиталась. $($x.L): НЕ удаляю." }
            else {
                Good "файлы перенесены и проверены: $($b1.Count) шт. → $dst"
                try {
                    Remove-Partition -DiskNumber $x.Disk -PartitionNumber $x.Part -Confirm:$false -ErrorAction Stop
                    Start-Sleep -Seconds 2; Update-HostStorageCache -ErrorAction SilentlyContinue
                    $mx = (Get-PartitionSupportedSize -DriveLetter $y.L).SizeMax
                    Resize-Partition -DriveLetter $y.L -Size $mx -ErrorAction Stop
                    Good ("готово: диск {0}: теперь {1:N1} ГБ" -f $y.L, ($mx / 1GB))
                } catch { Bad "Не получилось до конца: $($_.Exception.Message)"; Info ('Файлы в безопасности в папке на диске ' + $y.L + ':. Остальное — Диски → 6 → 3.') }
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
        Item '8' 'Починить Рабочий стол' 'White' 'вернуть все ярлыки на экран'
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
            '5' { Change-Letter } '6' { Resize-Disk } '7' { Disk-Tidy } '8' { Fix-Desktop; Pause-Key } default { return }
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
                    $moved.Add("убрал служебный диск ${dl}: (Ventoy)")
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
    # Одна программа: снаружи только Fleshka-Mastera.exe. Старые ярлыки .cmd и инструкцию — в «_Старое_можно_удалить».
    $rootExe = Join-Path $root 'Fleshka-Mastera.exe'; $newExe = Join-Path $mainDir 'Fleshka-Mastera.new'
    # в окне программа обновляет себя сама (и может как раз дописывать .new) — тут не трогаем
    if ($env:MK_GUI -ne '1' -and (Test-Path -LiteralPath $newExe) -and (Get-Item -LiteralPath $newExe).Length -gt 50000) {
        $need = -not (Test-Path -LiteralPath $rootExe)
        if (-not $need) { try { $need = (Get-FileHash -LiteralPath $rootExe).Hash -ne (Get-FileHash -LiteralPath $newExe).Hash } catch {} }
        if ($need) { try { Copy-Item -LiteralPath $newExe -Destination $rootExe -Force -ErrorAction Stop; $moved.Add('Fleshka-Mastera.exe обновлена') } catch {} }
    }
    if ((Test-Path -LiteralPath $rootExe) -and (Get-Item -LiteralPath $rootExe).Length -gt 50000) {
        foreach ($o in 'ПРОВЕРИТЬ_ПК.cmd', 'ЭКРАН_МИГАЕТ.cmd', 'СОБРАТЬ_ФЛЕШКУ.cmd', 'Инструкция.txt', 'MASTER\Master.exe') { $op = Join-Path $root $o; if (Test-Path -LiteralPath $op) { Park $op } }
    }
    # 2. Старые копии программы в других папках
    $copies = Get-ChildItem $root -Recurse -Depth 2 -Filter 'Uskorit-Perenesti.ps1' -File -ErrorAction SilentlyContinue |
        Where-Object { $_.DirectoryName -ne $mainDir -and $_.FullName -notlike "$old*" -and $_.FullName -ne $me }
    foreach ($c in $copies) {
        $top = $c.Directory; if ($top.Name -eq 'MASTER') { $top = $top.Parent }
        $kitNames = 'MASTER', 'FLESHKA', 'ventoy', 'ISO', 'ПРОВЕРИТЬ_ПК.cmd', 'ПРОЧТИ.txt', 'Инструкция.txt', 'Build-Stick.ps1', 'СОБРАТЬ_ФЛЕШКУ.cmd', 'ЭКРАН_МИГАЕТ.cmd', 'Fleshka-Mastera.exe'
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
    $parts = @(Get-ChildItem $root -Recurse -Depth 3 -Filter '*.part' -File -ErrorAction SilentlyContinue | Where-Object { $_.FullName -notlike "$old*" })
    if ($moved.Count -or $parts.Count) {
        Say "Навёл порядок на флешке $drv"
        foreach ($m in $moved) { Info "  - $m" }
        if ($moved.Count) { Info "Старое лежит в $old — проверь и удали папку, когда захочешь." }
        if ($parts.Count) { Info ("Недокачано файлов: {0} — докачает пункт 9." -f $parts.Count) }
        Start-Sleep -Seconds 3
    }
}

# ========================= МЕНЮ =========================

# ---- Самообновление: новый fleshka-mastera.zip в «Загрузках» или на Рабочем столе сам ставится на флешку ----
function VerNum([string]$v) { if ($v -match '^(\d{4})-(\d{2})-(\d{2})\.(\d+)$') { return [int64]("$($Matches[1])$($Matches[2])$($Matches[3])") * 1000 + [int]$Matches[4] }; return 0 }
function Self-Update {
    if ($Zamer -or $PSScriptRoot -like 'C:\MasterKit*' -or $env:MK_GUI -eq '1') { return }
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
    if ($bad.Count) { Bad ("Флешка не записала {0} файл(ов). Другой порт или флешка." -f $bad.Count); return }
    Good "Обновил программу до версии $bestS — перезапускаю."
    Start-Sleep -Seconds 2
    $arg = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""; if ($Check) { $arg += ' -Check' }
    try { Stop-Transcript | Out-Null } catch {}
    Remove-Item -LiteralPath $script:trFile -Force -ErrorAction SilentlyContinue
    if (Test-Path "$env:SystemRoot\System32\conhost.exe") { Start-Process "$env:SystemRoot\System32\conhost.exe" -ArgumentList ("powershell.exe " + $arg) } else { Start-Process powershell.exe -ArgumentList $arg }
    exit
}
if ($env:MK_GUI -eq '1') { . (Join-Path $PSScriptRoot 'Gui-Mode.ps1') }
if ($Zamer) { Show-Zamer; Finish-Run; exit }
if ($Action -and $Action -ne 'init') {
    # окно программы само показывает главный экран и меню; здесь — только одно выбранное действие
    switch ($Action) {
        'check'   { Check-PC }
        'zamer'   { Show-Zamer }
        'hw'      { Hardware-Info }
        'ekran'   { $ek = Join-Path $PSScriptRoot 'Ekran-Migaet.ps1'; if (Test-Path $ek) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $ek } }
        'stick'   { Check-Stick }
        'upgrade' { Upgrade-PC }
        'disks'   { Disk-Menu }
        'light'   { $lt = Join-Path $PSScriptRoot 'Light-Tweaks.ps1'; if (Test-Path $lt) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $lt } }
        'undo'    { Undo-Menu }
        'install' { $ia = Join-Path $PSScriptRoot 'Install-All.ps1'; if (Test-Path $ia) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $ia } }
    }
    Finish-Run; exit
}
if ($Action -ne 'init') { try { Self-Update } catch {} }
try { Tidy-Stick } catch { Bad 'Порядок на флешке навести не получилось, это не мешает работе.' }
try { Fix-Desktop -Quiet } catch {}
try { Move-OldData } catch {}
try { Stick-Quick } catch {}
if ($Action -eq 'init') { exit }
if ($Check -and $env:MK_GUI -ne '1') { Check-PC }
while ($true) {
    Banner "версия $KitVersion"
    Section 'Главное'
    Item '1' 'ПРОВЕРИТЬ И УСКОРИТЬ ПК' 'Green' 'начни отсюда: сам найдёт, что тормозит, и спросит, исправить ли'
    Item '6' 'Замер: было / стало' 'White' 'насколько стал быстрее'
    Item '7' 'Что внутри ПК' 'White' 'память, плата, диски, батарея — без CPU-Z'
    Item '8' 'Мигает экран' 'White' 'сам найдёт причину и уберёт'
    Item '9' 'Флешка: всё ли скачано' 'White' 'проверит и докачает'
    Section 'Ещё'
    Item '2' 'Апгрейд: что докупить' 'White' 'цены Hotline и OLX'
    Item '3' 'Диски' 'White' 'порядок, перенос, буквы, размер'
    Item '4' 'Убрать рекламу и лишние приложения'
    Item '5' 'Вернуть как было' 'White' 'откат любого шага'
    Item '10' 'Поставить драйверы и программы' 'White' 'с флешки, после установки Windows'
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
        '8' { $ek = Join-Path $PSScriptRoot 'Ekran-Migaet.ps1'; if (Test-Path $ek) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $ek } else { Bad 'Нет файла Ekran-Migaet.ps1 рядом с программой.'; Pause-Key } }
        '9' { Check-Stick }
        '10' { $ia = Join-Path $PSScriptRoot 'Install-All.ps1'; if (Test-Path $ia) { & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $ia } else { Bad 'Нет файла Install-All.ps1 рядом с программой.' }; Pause-Key }
        '0' { Finish-Run; exit }
    }
}
