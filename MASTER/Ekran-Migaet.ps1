# Флешка мастера: МИГАЕТ ЭКРАН — программа сама ищет причину и убирает её.
# Правила: ничего не меняем без «да»; перед изменениями проверенная точка восстановления;
# каждое изменение записывается в undo.json на флешке и откатывается («Вернуть как было»).
# Если похоже на железо (шлейф, матрица) — настройки не трогаем и честно говорим.
# Отчётов и журналов на ПК клиента не оставляем.

param([switch]$Undo, [switch]$After)
$EkranVersion = '2026-12-15.6'
$ErrorActionPreference = 'Continue'

$me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    if (-not $PSCommandPath) { Write-Host 'Запусти PowerShell от имени администратора и повтори.'; Read-Host 'Enter' | Out-Null; exit }
    $arg = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""; if ($Undo) { $arg += ' -Undo' }; if ($After) { $arg += ' -After' }
    if (Test-Path "$env:SystemRoot\System32\conhost.exe") {
        try { Start-Process "$env:SystemRoot\System32\conhost.exe" -Verb RunAs -ArgumentList ("powershell.exe " + $arg) -ErrorAction Stop }
        catch { Start-Process powershell.exe -Verb RunAs -ArgumentList $arg }
    } else { Start-Process powershell.exe -Verb RunAs -ArgumentList $arg }
    exit
}

# ------------------------- Вид -------------------------
try { $Host.UI.RawUI.WindowTitle = "Tunevo — мигает экран ($EkranVersion)" } catch {}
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
Set-Font | Out-Null
try { $Host.UI.RawUI.BackgroundColor = 'Black'; $Host.UI.RawUI.ForegroundColor = 'Gray' } catch {}
function UiW { $w = 72; try { $w = [math]::Max(44, [math]::Min(90, $Host.UI.RawUI.WindowSize.Width - 8)) } catch {}; return $w }
function Wrap([string]$t, [int]$ind) {
    $w = (UiW) - $ind; if ($w -lt 20) { $w = 20 }
    $out = @(); $line = ''
    foreach ($word in ($t -split ' ')) {
        if (($line.Length + $word.Length + 1) -gt $w -and $line) { $out += $line; $line = $word } else { if ($line) { $line += ' ' + $word } else { $line = $word } }
    }
    if ($line -or -not $out.Count) { $out += $line }
    return ,$out   # запятая: иначе одна строка распадается на буквы
}
function Head([string]$t) {
    Clear-Host; $w = UiW
    Write-Host ''
    Write-Host ('  ' + ([string][char]0x2550 * $w)) -ForegroundColor DarkMagenta
    Write-Host ('   ' + [char]0x2593 + [char]0x2592 + [char]0x2591 + '  ФЛЕШКА МАСТЕРА  ·  ' + $t) -ForegroundColor White
    Write-Host ('  ' + ([string][char]0x2550 * $w)) -ForegroundColor DarkMagenta
}
function Say([string]$t)  { Write-Host ''; $ls = Wrap $t 5; Write-Host ('   ' + [char]0x25BA + ' ') -ForegroundColor Magenta -NoNewline; Write-Host $ls[0] -ForegroundColor Cyan; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('     ' + $x) -ForegroundColor Cyan } }
function Info([string]$t) { $ls = Wrap $t 7; Write-Host ('     ' + [char]0x2022 + ' ') -ForegroundColor DarkGray -NoNewline; Write-Host $ls[0]; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('       ' + $x) } }
function Good([string]$t) { $ls = Wrap $t 8; Write-Host '    ' -NoNewline; Write-Host (' ' + [char]0x221A + ' ') -BackgroundColor DarkGreen -ForegroundColor White -NoNewline; Write-Host (' ' + $ls[0]) -ForegroundColor Green; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('        ' + $x) -ForegroundColor Green } }
function Bad([string]$t)  { $ls = Wrap $t 8; Write-Host '    ' -NoNewline; Write-Host ' ! ' -BackgroundColor DarkYellow -ForegroundColor Black -NoNewline; Write-Host (' ' + $ls[0]) -ForegroundColor Yellow; foreach ($x in ($ls | Select-Object -Skip 1)) { Write-Host ('        ' + $x) -ForegroundColor Yellow } }
function Big([string]$t, [string]$bg) { Write-Host ''; Write-Host '    ' -NoNewline; Write-Host ("  $t  ") -BackgroundColor $bg -ForegroundColor White }
function Ask([string]$q)  { Write-Host ''; Write-Host '    ' -NoNewline; Write-Host ' ? ' -BackgroundColor DarkMagenta -ForegroundColor White -NoNewline; Write-Host (' ' + $q + ' ') -ForegroundColor White -NoNewline; Write-Host '[д/н]: ' -ForegroundColor Yellow -NoNewline; $a = Read-Host; return ("$a" -match '^(д|Д|l|L|y|Y)') }
# Вопрос с тремя ответами: 1 да, 2 нет, 3 не знаю
function Ask3([string]$q) {
    Write-Host ''; Write-Host '    ' -NoNewline; Write-Host ' ? ' -BackgroundColor DarkMagenta -ForegroundColor White -NoNewline; Write-Host (' ' + $q) -ForegroundColor White
    Write-Host '       1 — да    2 — нет    3 — не знаю: ' -ForegroundColor Yellow -NoNewline
    $a = "$(Read-Host)".Trim()
    if ($a -match '^(1|д|Д|y|Y|l|L)') { return 'yes' }; if ($a -match '^(2|н|Н|n|N)') { return 'no' }; return 'unk'
}
function Pause-Key { Write-Host ''; Write-Host '   ' -NoNewline; Write-Host ' Enter ' -BackgroundColor DarkBlue -ForegroundColor White -NoNewline; Write-Host '  дальше' -ForegroundColor DarkGray -NoNewline; Read-Host | Out-Null }
# Ждёт клавишу не дольше $sec секунд. $true — нажали «д».
function Ask-Timed([string]$q, [int]$sec) {
    Write-Host ''; Write-Host '    ' -NoNewline; Write-Host ' ? ' -BackgroundColor DarkMagenta -ForegroundColor White -NoNewline; Write-Host (' ' + $q + ' [д/н] ') -ForegroundColor White
    try {
        while ([Console]::KeyAvailable) { [Console]::ReadKey($true) | Out-Null }
        $end = (Get-Date).AddSeconds($sec)
        while ((Get-Date) -lt $end) {
            $left = [int][math]::Ceiling(($end - (Get-Date)).TotalSeconds)
            Write-Host ("`r       осталось {0,2} сек (не ответишь — верну как было) " -f $left) -ForegroundColor DarkGray -NoNewline
            if ([Console]::KeyAvailable) { $k = [Console]::ReadKey($true); Write-Host ''; return ("$($k.KeyChar)" -match '^(д|Д|l|L|y|Y)$') }
            Start-Sleep -Milliseconds 250
        }
        Write-Host ''; return $false
    } catch { $a = Read-Host '   '; return ("$a" -match '^(д|Д|l|L|y|Y)') }
}

# ------------------------- Общее -------------------------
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
$undoFile = Join-Path $kitDir 'undo.json'
# Windows PowerShell 5.1 отдаёт массив из ConvertFrom-Json одним куском — раскладываем по одному (и чиним вложенность старых версий)
function Flat($x) { if ($null -eq $x) { return }; if ($x -is [array]) { foreach ($y in $x) { Flat $y } } else { $x } }
function Load-Undo { if (Test-Path $undoFile) { try { $j = Get-Content $undoFile -Raw -Encoding UTF8 | ConvertFrom-Json; return @(Flat $j) } catch {} }; return @() }
function Save-Undo($list) { ConvertTo-Json -InputObject @($list) -Depth 6 | Set-Content -Path $undoFile -Encoding UTF8 }
$script:Rep = New-Object System.Collections.Generic.List[string]
function AddRep([string]$t) { $script:Rep.Add($t) }
$script:changes = New-Object System.Collections.Generic.List[object]

$ClassKey = 'HKLM:\SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}'
$DwmKey = 'HKLM:\SOFTWARE\Microsoft\Windows\Dwm'
$SubVideo = '7516b95f-f776-4464-8c53-06167f40cc99'
$AdaptBr = 'fbd9aa66-9553-4097-ba44-ed6e9d65eab8'
$SafeTask = 'MasterKitEkranSafe'
$AfterTask = 'MasterKitEkran'

# ------------------------- Сбор сведений -------------------------
function Intel-Gen([string]$id) {
    if ($id -notmatch 'DEV_([0-9A-Fa-f]{4})') { return '' }
    $d = $Matches[1].ToUpper()
    if ($d -match '^01[0-2][0-9A-F]$') { return 'Sandy Bridge (HD 2000/3000), 2011' }
    if ($d -match '^01[56][0-9A-F]$') { return 'Ivy Bridge (HD 2500/4000), 2012' }
    if ($d -match '^(04|0A|0C|0D)[0-9A-F]{2}$') { return 'Haswell (HD 4x00/5000), 2013' }
    if ($d -match '^16[0-9A-F]{2}$') { return 'Broadwell, 2014' }
    return ''
}
function Get-Gpus {
    $out = @()
    $ents = @(Get-CimInstance Win32_PnPEntity -Filter "PNPClass='Display'" -ErrorAction SilentlyContinue)
    $drvs = @(Get-CimInstance Win32_PnPSignedDriver -Filter "DeviceClass='DISPLAY'" -ErrorAction SilentlyContinue)
    $vcs = @(Get-CimInstance Win32_VideoController -ErrorAction SilentlyContinue)
    foreach ($e in $ents) {
        $id = "$($e.PNPDeviceID)"
        $d = $drvs | Where-Object { "$($_.DeviceID)" -eq $id } | Select-Object -First 1
        $v = $vcs | Where-Object { "$($_.PNPDeviceID)" -eq $id } | Select-Object -First 1
        $ven = 'other'
        if ($id -match 'VEN_8086') { $ven = 'intel' } elseif ($id -match 'VEN_10DE') { $ven = 'nvidia' } elseif ($id -match 'VEN_1002') { $ven = 'amd' }
        elseif ("$($e.Name)" -match 'Intel') { $ven = 'intel' } elseif ("$($e.Name)" -match 'NVIDIA') { $ven = 'nvidia' }
        $basic = ("$($e.Service)" -eq 'BasicDisplay' -or "$($d.InfName)" -eq 'display.inf')
        $date = $null; try { if ($d.DriverDate) { $date = [datetime]$d.DriverDate } } catch {}
        $out += [pscustomobject]@{
            Name = "$($e.Name)"; Id = $id; Ven = $ven; Basic = $basic; Err = [int]$e.ConfigManagerErrorCode
            Ver = "$($d.DriverVersion)"; Date = $date; Prov = "$($d.DriverProviderName)"
            Hz = [int]$v.CurrentRefreshRate; W = [int]$v.CurrentHorizontalResolution; H = [int]$v.CurrentVerticalResolution
            Gen = $(if ($ven -eq 'intel') { Intel-Gen $id } else { '' })
        }
    }
    return $out
}
function Get-DispEvents {
    $r = [pscustomobject]@{ tdr = 0; nv = 0; igfx = 0; last = $null }
    try {
        $ev = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; Level = 1, 2, 3; StartTime = (Get-Date).AddDays(-14) } -MaxEvents 5000 -ErrorAction Stop |
            Where-Object { @('Display', 'nvlddmkm', 'igfx', 'igfxn', 'igfxnd') -contains $_.ProviderName })
        foreach ($e in $ev) {
            if ($e.ProviderName -eq 'Display') { $r.tdr++ } elseif ($e.ProviderName -eq 'nvlddmkm') { $r.nv++ } else { $r.igfx++ }
            if (-not $r.last -or $e.TimeCreated -gt $r.last) { $r.last = $e.TimeCreated }
        }
    } catch {}
    return $r
}
function Get-Scheme { $s = (powercfg /getactivescheme 2>$null) -join ' '; if ($s -match '([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})') { return $Matches[1] }; return $null }
function Get-PowerVal([string]$sub, [string]$set) {
    $q = (powercfg /q SCHEME_CURRENT $sub $set 2>$null) -join "`n"
    $hex = [regex]::Matches($q, '0x([0-9a-fA-F]{8})')
    if ($hex.Count -lt 2) { return $null }
    return @([Convert]::ToInt32($hex[$hex.Count - 2].Groups[1].Value, 16), [Convert]::ToInt32($hex[$hex.Count - 1].Groups[1].Value, 16))
}
function Get-IntelKeys($gpus) {
    $keys = @()
    foreach ($g in @($gpus | Where-Object { $_.Ven -eq 'intel' -and -not $_.Basic })) {
        $dk = $null; try { $dk = "$((Get-PnpDeviceProperty -InstanceId $g.Id -KeyName 'DEVPKEY_Device_Driver' -ErrorAction Stop).Data)" } catch {}
        if ($dk -match '\\(\d{4})$') { $p = "$ClassKey\$($Matches[1])"; if (Test-Path $p) { $keys += $p } }
    }
    if (-not $keys.Count) {
        foreach ($k in @(Get-ChildItem $ClassKey -ErrorAction SilentlyContinue | Where-Object { $_.PSChildName -match '^\d{4}$' })) {
            $p = "$ClassKey\$($k.PSChildName)"
            try { $pp = Get-ItemProperty -LiteralPath $p -ErrorAction Stop; if ("$($pp.ProviderName) $($pp.DriverDesc)" -match 'Intel') { $keys += $p } } catch {}
        }
    }
    return @($keys | Select-Object -Unique)
}
function Get-RegDword([string]$path, [string]$name) { try { return [int](Get-ItemProperty -LiteralPath $path -Name $name -ErrorAction Stop).$name } catch { return $null } }

# ---- Частота обновления экрана ----
function Init-Disp {
    if ('MKDisp.Api' -as [type]) { return $true }
    try {
        Add-Type -Namespace MKDisp -Name Api -MemberDefinition @"
[StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
public struct DM { [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string DeviceName; public short SpecVersion; public short DriverVersion; public short Size; public short DriverExtra; public int Fields; public int PosX; public int PosY; public int Orientation; public int FixedOutput; public short Color; public short Duplex; public short YResolution; public short TTOption; public short Collate; [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string FormName; public short LogPixels; public int BitsPerPel; public int PelsWidth; public int PelsHeight; public int DisplayFlags; public int Frequency; public int ICMMethod; public int ICMIntent; public int MediaType; public int DitherType; public int Reserved1; public int Reserved2; public int PanningWidth; public int PanningHeight; }
[DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern bool EnumDisplaySettings(string dev, int mode, ref DM dm);
[DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int ChangeDisplaySettings(ref DM dm, int flags);
"@ -ErrorAction Stop
        return $true
    } catch { return $false }
}
function Get-Mode([int]$i) {
    $dm = New-Object MKDisp.Api+DM
    $dm.Size = [Runtime.InteropServices.Marshal]::SizeOf([type][MKDisp.Api+DM])
    if ([MKDisp.Api]::EnumDisplaySettings($null, $i, [ref]$dm)) { return $dm }
    return $null
}
function Set-Hz([int]$hz, [bool]$save) {
    $dm = Get-Mode -1; if (-not $dm) { return $false }
    $dm.Frequency = $hz; $dm.Fields = 0x400000
    $flags = 0; if ($save) { $flags = 1 }   # 1 = запомнить в настройках, 0 = только до перезагрузки
    return ([MKDisp.Api]::ChangeDisplaySettings([ref]$dm, $flags) -eq 0)
}
function Get-HzInfo {
    if (-not (Init-Disp)) { return $null }
    $cur = Get-Mode -1; if (-not $cur) { return $null }
    $has60 = $false; $mw = 0; $mh = 0
    for ($i = 0; $i -lt 3000; $i++) {
        $m = Get-Mode $i; if (-not $m) { break }
        if ($m.PelsWidth -eq $cur.PelsWidth -and $m.PelsHeight -eq $cur.PelsHeight -and $m.Frequency -eq 60) { $has60 = $true }
        if ($m.BitsPerPel -ge 32 -and ($m.PelsWidth * $m.PelsHeight) -gt ($mw * $mh)) { $mw = $m.PelsWidth; $mh = $m.PelsHeight }
    }
    return [pscustomobject]@{ Hz = $cur.Frequency; W = $cur.PelsWidth; H = $cur.PelsHeight; Has60 = $has60; MaxW = $mw; MaxH = $mh }
}
function Has60At([int]$w, [int]$h) {
    for ($i = 0; $i -lt 3000; $i++) { $m = Get-Mode $i; if (-not $m) { break }; if ($m.PelsWidth -eq $w -and $m.PelsHeight -eq $h -and $m.Frequency -eq 60) { return $true } }
    return $false
}
function Set-Res([int]$w, [int]$h, [int]$hz, [bool]$save) {
    $dm = Get-Mode -1; if (-not $dm) { return $false }
    $dm.PelsWidth = $w; $dm.PelsHeight = $h; $dm.Fields = 0x80000 -bor 0x100000
    if ($hz -gt 0) { $dm.Frequency = $hz; $dm.Fields = $dm.Fields -bor 0x400000 }
    $flags = 0; if ($save) { $flags = 1 }
    return ([MKDisp.Api]::ChangeDisplaySettings([ref]$dm, $flags) -eq 0)
}

# ------------------------- Страховки -------------------------
$script:restoreDone = $false
function Make-RestorePoint {
    if ($script:restoreDone) { return $true }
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
        $job = Start-Job -ScriptBlock { Checkpoint-Computer -Description 'Tunevo: перед исправлением мигания' -RestorePointType MODIFY_SETTINGS -ErrorAction Stop -WarningAction SilentlyContinue }
        $end = (Get-Date).AddMinutes(4)
        while ($job.State -eq 'Running' -and (Get-Date) -lt $end) { Write-Host ("`r       создаю, жди (не дольше {0} сек)  " -f [int]($end - (Get-Date)).TotalSeconds) -ForegroundColor DarkGray -NoNewline; Start-Sleep -Seconds 2 }
        Write-Host ''
        if ($job.State -eq 'Running') { $err = 'Windows делает точку слишком долго (больше 4 минут).'; Stop-Job $job -ErrorAction SilentlyContinue }
        elseif ($job.State -eq 'Failed') { try { $err = "$($job.ChildJobs[0].JobStateInfo.Reason.Message)" } catch {} }
        Remove-Job $job -Force -ErrorAction SilentlyContinue
    } catch { $err = $_.Exception.Message }
    if ($null -eq $oldFreq) { Remove-ItemProperty $srk -Name SystemRestorePointCreationFrequency -ErrorAction SilentlyContinue } else { Set-ItemProperty $srk -Name SystemRestorePointCreationFrequency -Value $oldFreq -Type DWord -ErrorAction SilentlyContinue }
    $rp = $null; try { $rp = Get-ComputerRestorePoint -ErrorAction Stop | Sort-Object SequenceNumber | Select-Object -Last 1 } catch {}
    $rpTime = $null; if ($rp) { try { $rpTime = [Management.ManagementDateTimeConverter]::ToDateTime($rp.CreationTime) } catch {} }
    if ($rpTime -and $rpTime -gt (Get-Date).AddMinutes(-30)) { Good ("точка восстановления создана и проверена ({0:HH:mm})" -f $rpTime) }
    else {
        Bad 'Точку восстановления создать НЕ получилось.'
        if ($err) { Info $err }
        Info 'Мои изменения всё равно можно отменить: пункт «Отменить исправления».'
        if (-not (Ask 'Всё равно продолжить?')) { return $false }
    }
    $script:restoreDone = $true
    return $true
}
function Enc([string]$cmd) { return [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($cmd)) }
# Если ноутбук перезагрузят посреди проверки без драйвера — при включении драйвер вернётся сам
function Register-Safe([string]$id) {
    $idq = $id.Replace("'", "''")
    $cmd = "Enable-PnpDevice -InstanceId '$idq' -Confirm:`$false -ErrorAction SilentlyContinue; Unregister-ScheduledTask -TaskName '$SafeTask' -Confirm:`$false -ErrorAction SilentlyContinue"
    try {
        $act = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument ("-NoProfile -ExecutionPolicy Bypass -EncodedCommand " + (Enc $cmd))
        $trg = New-ScheduledTaskTrigger -AtStartup
        $pr = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
        Register-ScheduledTask -TaskName $SafeTask -Action $act -Trigger $trg -Principal $pr -Force -ErrorAction Stop | Out-Null
        return $true
    } catch { return $false }
}
function Unregister-Safe { Unregister-ScheduledTask -TaskName $SafeTask -Confirm:$false -ErrorAction SilentlyContinue }
function Register-After {
    # Задача запускает программу прямо с флешки. Флешки нет — задача сама себя удаляет. Копий на ПК нет.
    if (-not $PSCommandPath) { return $false }
    $exe = Join-Path (Split-Path $PSScriptRoot -Parent) 'Fleshka-Mastera.exe'
    if ((Test-Path -LiteralPath $exe) -and $kitDir -ne 'C:\MasterKit') { $run = "start `"`" `"$exe`" /ekranafter"; $chk = $exe }
    else { $run = "start `"`" powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -After"; $chk = $PSCommandPath }
    if ($kitDir -eq 'C:\MasterKit' -and $env:TEMP -and $PSCommandPath -like "$env:TEMP*") {
        # запуск одной командой без флешки: из TEMP файл удалится, поэтому временная копия в C:\MasterKit (уберётся после проверки)
        try { Copy-Item -LiteralPath $PSCommandPath -Destination "$kitDir\Ekran.ps1" -Force -ErrorAction Stop } catch { return $false }
        $chk = "$kitDir\Ekran.ps1"; $run = "start `"`" powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$chk`" -After"
    }
    try {
        $act = New-ScheduledTaskAction -Execute 'cmd.exe' -Argument "/c if exist `"$chk`" ($run) else (schtasks /delete /tn $AfterTask /f)"
        $trg = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"; $trg.Delay = 'PT40S'
        $pr = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Highest
        Register-ScheduledTask -TaskName $AfterTask -Action $act -Trigger $trg -Principal $pr -Force -ErrorAction Stop | Out-Null
        return $true
    } catch { return $false }
}
function Unregister-After {
    Unregister-ScheduledTask -TaskName $AfterTask -Confirm:$false -ErrorAction SilentlyContinue
    $o = 'C:\MasterKit'
    Remove-Item -LiteralPath (Join-Path $o 'Ekran.ps1') -Force -ErrorAction SilentlyContinue
    if ((Test-Path -LiteralPath $o) -and -not @(Get-ChildItem -LiteralPath $o -Force -ErrorAction SilentlyContinue).Count) { Remove-Item -LiteralPath $o -Force -ErrorAction SilentlyContinue }
}
function Dev-Status([string]$id) { try { return "$((Get-PnpDevice -InstanceId $id -ErrorAction Stop).Status)" } catch { return '' } }

# ------------------------- Проверка без драйвера -------------------------
# Выключаем драйвер Intel на 30 секунд: Windows показывает картинку «простым» драйвером.
# Мигает и так — значит железо. Перестало — значит драйвер или его настройки.
function Test-NoDriver($intel) {
    Say 'Главная проверка: на 30 секунд выключаю драйвер Intel'
    Info 'Картинка станет крупнее и проще, экран 1–2 раза моргнёт — это нормально.'
    Info 'Смотри на экран: мигает или нет. Через 30 секунд всё вернётся само.'
    if (-not (Ask 'Начать проверку?')) { return $null }
    $null = Register-Safe $intel.Id
    $ok = $false
    try {
        Disable-PnpDevice -InstanceId $intel.Id -Confirm:$false -ErrorAction Stop
        Start-Sleep -Seconds 3
        if ((Dev-Status $intel.Id) -eq 'OK') { Bad 'Windows не даёт выключить драйвер без перезагрузки — эту проверку пропускаю.' }
        else {
            $ok = $true
            Write-Host ''
            Write-Host '    ' -NoNewline; Write-Host '  СМОТРИ НА ЭКРАН: МИГАЕТ?  ' -BackgroundColor DarkMagenta -ForegroundColor White
            try {
                while ([Console]::KeyAvailable) { [Console]::ReadKey($true) | Out-Null }
                $end = (Get-Date).AddSeconds(30)
                while ((Get-Date) -lt $end) {
                    Write-Host ("`r       осталось {0,2} сек (любая клавиша — закончить раньше) " -f [int][math]::Ceiling(($end - (Get-Date)).TotalSeconds)) -ForegroundColor DarkGray -NoNewline
                    if ([Console]::KeyAvailable) { [Console]::ReadKey($true) | Out-Null; break }
                    Start-Sleep -Milliseconds 250
                }
                Write-Host ''
            } catch { Start-Sleep -Seconds 30 }
        }
    } catch { Bad "Выключить драйвер не получилось: $($_.Exception.Message)" }
    finally {
        Enable-PnpDevice -InstanceId $intel.Id -Confirm:$false -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 4
        if ((Dev-Status $intel.Id) -ne 'OK') { Start-Sleep -Seconds 3; Enable-PnpDevice -InstanceId $intel.Id -Confirm:$false -ErrorAction SilentlyContinue; Start-Sleep -Seconds 4 }
    }
    if ((Dev-Status $intel.Id) -eq 'OK') { Unregister-Safe; Good 'драйвер Intel снова включён' }
    else { Bad 'Драйвер сам не включился. Перезагрузи компьютер — он включится сам при запуске.' }
    if (-not $ok) { return $null }
    return (Ask3 'Пока картинка была крупной (без драйвера), экран МИГАЛ?')
}

# ------------------------- Драйвер из Центра обновления -------------------------
function Install-DriverWU {
    Say 'Ищу драйвер видеокарты в Центре обновления Windows (может занять 2–5 минут)'
    $svc = Get-Service wuauserv -ErrorAction SilentlyContinue
    $oldStart = $null
    if ($svc -and "$($svc.StartType)" -eq 'Disabled') { $oldStart = 'Disabled'; Set-Service wuauserv -StartupType Manual -ErrorAction SilentlyContinue }
    $done = $false
    try {
        Start-Service wuauserv -ErrorAction SilentlyContinue
        $s = New-Object -ComObject Microsoft.Update.Session
        $res = $s.CreateUpdateSearcher().Search("IsInstalled=0 and Type='Driver'")
        $col = New-Object -ComObject Microsoft.Update.UpdateColl
        foreach ($u in $res.Updates) {
            if (("$($u.DriverClass)" -match 'Display' -or "$($u.Title)" -match 'Display|Graphics|Видео') -and $u.EulaAccepted) { $col.Add($u) | Out-Null; Info "найден: $($u.Title)" }
        }
        if ($col.Count -eq 0) { Bad 'В Центре обновления драйвера видеокарты нет.'; Info 'Поставь драйвер с флешки: MASTER\2_Установить_драйверы_и_программы.cmd (SDIO).' }
        elseif (Ask 'Установить найденный драйвер?') {
            $d = $s.CreateUpdateDownloader(); $d.Updates = $col; $null = $d.Download()
            $i = $s.CreateUpdateInstaller(); $i.Updates = $col; $r = $i.Install()
            if ($r.ResultCode -eq 2 -or $r.ResultCode -eq 3) { Good 'драйвер установлен'; $done = $true; AddRep 'Драйвер из Центра обновления: установлен' }
            else { Bad "Установка не удалась (код $($r.ResultCode))."; AddRep "Драйвер из Центра обновления: ошибка $($r.ResultCode)" }
        }
    } catch { Bad "Центр обновления не ответил: $($_.Exception.Message)"; Info 'Поставь драйвер с флешки: MASTER\2_Установить_драйверы_и_программы.cmd (SDIO).' }
    if ($oldStart) { Stop-Service wuauserv -Force -ErrorAction SilentlyContinue; Set-Service wuauserv -StartupType Disabled -ErrorAction SilentlyContinue }
    return $done
}

# ------------------------- Откат -------------------------
function Undo-Ekran {
    $list = @(Load-Undo); $mine = @($list | Where-Object { $_.type -eq 'ekran' })
    if (-not $mine.Count) { Info 'Откатывать нечего: программа против мигания ничего не меняла.'; return }
    foreach ($e in $mine) {
        foreach ($c in @($e.changes)) {
            try {
                switch ("$($c.k)") {
                    'reg' { if ($c.had) { Set-ItemProperty -LiteralPath $c.path -Name $c.name -Value ([int]$c.old) -Type DWord -ErrorAction Stop } else { Remove-ItemProperty -LiteralPath $c.path -Name $c.name -ErrorAction SilentlyContinue } }
                    'pw' { powercfg /setacvalueindex $c.scheme $c.sub $c.set ([int]$c.ac) 2>$null | Out-Null; powercfg /setdcvalueindex $c.scheme $c.sub $c.set ([int]$c.dc) 2>$null | Out-Null; powercfg /setactive (Get-Scheme) 2>$null | Out-Null }
                    'hz' { if (Init-Disp) { $null = Set-Hz ([int]$c.old) $true } }
                    'res' { if (Init-Disp) { $null = Set-Res ([int]$c.w) ([int]$c.h) ([int]$c.hz) $true } }
                }
                Good "вернул: $($c.title)"
            } catch { Bad "Не вернулось: $($c.title) — $($_.Exception.Message)" }
        }
    }
    Save-Undo @($list | Where-Object { $_.type -ne 'ekran' })
    Unregister-After
    Info 'Чтобы всё точно вернулось, перезагрузи компьютер.'
}
function Save-Changes {
    if (-not $script:changes.Count) { return }
    $l = @(Load-Undo) + [pscustomobject]@{ type = 'ekran'; changes = @($script:changes); when = (Get-Date).ToString('s') }
    Save-Undo $l
}

# ------------------------- Отчёт мастеру (как в главной программе) -------------------------
function Send-Report {
    if (-not $script:Rep.Count) { return }
    if (-not (Ask 'Отправить сводку мастеру (только железо и что сделано)?')) { return }
    $txt = @("Tunevo, мигает экран $EkranVersion, $(Get-Date -Format 'dd.MM.yyyy HH:mm')") + @($script:Rep)
    $t = ($txt -join "`n")
    foreach ($x in @($env:USERPROFILE, $env:USERNAME, $env:COMPUTERNAME, $env:USERDOMAIN)) { if ("$x".Length -ge 2) { $t = $t.Replace("$x", '<скрыто>') } }
    $link = ''
    try { [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 } catch {}
    try {
        $r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri 'https://paste.rs/' -Body ([Text.Encoding]::UTF8.GetBytes($t)) -ContentType 'text/plain; charset=utf-8' -TimeoutSec 25 -ErrorAction Stop
        $u = "$($r.Content)".Trim(); if ($u -match '^https://paste\.rs/(\w+)') { $link = 'paste.rs/' + $Matches[1] }
    } catch {}
    if (-not $link) {
        try {
            $form = 'syntax=text&expiry_days=30&content=' + [uri]::EscapeDataString($t)
            $r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri 'https://dpaste.com/api/v2/' -Body ([Text.Encoding]::UTF8.GetBytes($form)) -ContentType 'application/x-www-form-urlencoded; charset=utf-8' -TimeoutSec 25 -ErrorAction Stop
            $u = "$($r.Content)".Trim(); if ($u -match '^https://dpaste\.com/(\w+)') { $link = 'dpaste.com/' + $Matches[1] }
        } catch {}
    }
    if ($link) { Write-Host ''; Write-Host '    ' -NoNewline; Write-Host '  ОТПРАВЛЕНО  ' -BackgroundColor DarkGreen -ForegroundColor White -NoNewline; Write-Host '   код: ' -NoNewline; Write-Host " $link " -BackgroundColor DarkMagenta -ForegroundColor White; Info 'Напиши этот код в чат.' }
    else { Bad 'Не отправилось (нет интернета?). Сфотографируй экран.' }
}
function Bye {
    try { Send-Report } catch {}
    Write-Host ''; Read-Host '   Enter — закрыть' | Out-Null
    # Запуск из временной папки (одной командой) — за собой не оставляем
    if ($PSCommandPath -and $env:TEMP -and $PSCommandPath -like "$env:TEMP*") { Remove-Item -LiteralPath $PSCommandPath -Force -ErrorAction SilentlyContinue }
    exit
}

# ------------------------- Вывод: железо -------------------------
function Say-Cable {
    Say 'Проверь монитор и кабель (5 минут)'
    Info '1) Выключи ПК и монитор. Вытащи кабель монитора с двух сторон, вставь плотно, закрути винтики.'
    Info '2) Другой кабель или другой вход: HDMI или DVI вместо VGA.'
    Info '3) Этот монитор к другому ПК, или другой монитор сюда. Мигает этот монитор везде — дело в мониторе.'
    Say 'Что делать'
    Info 'С другим кабелем или входом не мигает — поменять кабель.'
    Info 'Монитор мигает и на другом ПК — ремонт блока питания или подсветки монитора (часто вздутые конденсаторы) или другой монитор.'
}
function Say-Hardware([string]$why) {
    if (-not $script:isLaptop) {
        Big 'ПОХОЖЕ НА ЖЕЛЕЗО: МОНИТОР ИЛИ КАБЕЛЬ' 'DarkRed'
        Info $why
        Info 'Настройки Windows тут не помогут, поэтому я их не трогаю.'
        Say-Cable
        AddRep 'ВЫВОД: железо (монитор или кабель)'
        return
    }
    Big 'ПОХОЖЕ НА ЖЕЛЕЗО: ШЛЕЙФ ЭКРАНА ИЛИ МАТРИЦА' 'DarkRed'
    Info $why
    Info 'Настройки Windows тут не помогут, поэтому я их не трогаю.'
    Say 'Как проверить за минуту'
    Info '1) Подключи монитор или телевизор (HDMI/VGA), нажми Win+P → «Только второй экран». Там не мигает — точно шлейф или матрица.'
    Info '2) Медленно наклоняй крышку. Мигание меняется от наклона — почти точно шлейф.'
    Say 'Что делать'
    Info 'Сначала шлейф: снять рамку, переподключить разъём у матрицы и у платы, при нужде заменить (это дешевле).'
    Info 'Не помогло, или есть полосы и пятна, которые не уходят, — менять матрицу.'
    if ($script:model) { Info "Запчасти искать по модели: $($script:model)" }
    AddRep 'ВЫВОД: железо (шлейф или матрица)'
}

if ($env:MK_GUI -eq '1') { . (Join-Path $PSScriptRoot 'Gui-Mode.ps1') }
# ========================= ПОСЛЕ ПЕРЕЗАГРУЗКИ =========================
if ($Undo) { Head 'вернуть как было'; Undo-Ekran; Bye }
if ($After) {
    Head 'проверка после перезагрузки'
    Say 'Я поменял настройки против мигания, и компьютер перезагрузился.'
    $a = Ask3 'Экран сейчас МИГАЕТ?'
    Unregister-After
    if ($a -eq 'no') { Big 'ГОТОВО: МИГАНИЕ УШЛО' 'DarkGreen'; Info 'Если вернётся — запусти программу снова, там есть «Отменить исправления».'; AddRep 'После перезагрузки: мигания нет' }
    elseif ($a -eq 'yes') {
        AddRep 'После перезагрузки: всё ещё мигает'
        Bad 'Мои настройки не помогли.'
        if (Ask 'Вернуть настройки как было?') { Undo-Ekran }
        Info 'Дальше: переустановить драйвер с флешки (MASTER\2_Установить_драйверы_и_программы.cmd).'
        Info 'Не поможет — почти наверняка шлейф или матрица: проверь внешним монитором (Win+P).'
    } else { Info 'Понаблюдай. Программа на флешке: пункт «Мигает экран», там же «Отменить исправления».' }
    Bye
}

# ========================= ОСНОВНОЙ ЗАПУСК =========================
Head 'МИГАЕТ ЭКРАН'
# Прошлая проверка без драйвера прервалась? Вернуть драйвер.
if (Get-ScheduledTask -TaskName $SafeTask -ErrorAction SilentlyContinue) {
    foreach ($g in @(Get-PnpDevice -Class Display -ErrorAction SilentlyContinue | Where-Object { $_.Status -ne 'OK' -and $_.InstanceId -match 'VEN_8086' })) { Enable-PnpDevice -InstanceId $g.InstanceId -Confirm:$false -ErrorAction SilentlyContinue }
    Unregister-Safe; Start-Sleep -Seconds 3
}
if (@(Load-Undo | Where-Object { $_.type -eq 'ekran' }).Count) {
    Bad 'Программа уже меняла здесь настройки против мигания.'
    if (Ask 'Вернуть их как было (и выйти)?') { Undo-Ekran; Bye }
}

Say 'Смотрю компьютер, видеокарту и драйвер'
Info 'Подожди, это до минуты...'
$cs = Get-CimInstance Win32_ComputerSystem -ErrorAction SilentlyContinue
$bios = Get-CimInstance Win32_BIOS -ErrorAction SilentlyContinue
$os = Get-CimInstance Win32_OperatingSystem -ErrorAction SilentlyContinue
$script:model = (("$($cs.Manufacturer) $($cs.Model)") -replace '\s+', ' ').Trim()
$script:isLaptop = $false
try { foreach ($t in @((Get-CimInstance Win32_SystemEnclosure -ErrorAction Stop).ChassisTypes)) { if (@(8, 9, 10, 11, 12, 14, 18, 21, 30, 31, 32) -contains [int]$t) { $script:isLaptop = $true } } } catch {}
if (-not $script:isLaptop -and @(Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue).Count) { $script:isLaptop = $true }
$newOs = ([Environment]::OSVersion.Version -ge [version]'6.3')
$gpus = @(Get-Gpus)
$ev = Get-DispEvents
$hz = $null; try { $hz = Get-HzInfo } catch {}
$intel = $gpus | Where-Object { $_.Ven -eq 'intel' } | Select-Object -First 1
$nv = $gpus | Where-Object { $_.Ven -eq 'nvidia' } | Select-Object -First 1
$keys = @(Get-IntelKeys $gpus)
$ftc = @{}; foreach ($k in $keys) { $ftc[$k] = Get-RegDword $k 'FeatureTestControl' }
$dpstOn = $false; foreach ($k in $keys) { $v = $ftc[$k]; if ($null -eq $v -or -not ($v -band 0x10)) { $dpstOn = $true } }
$abr = Get-PowerVal $SubVideo $AdaptBr
$abrOn = ($abr -and ($abr[0] -ne 0 -or $abr[1] -ne 0))
$mpo = Get-RegDword $DwmKey 'OverlayTestMode'
$mpoOn = ($mpo -ne 5)

Info "Модель: $($script:model)   BIOS: $($bios.SMBIOSBIOSVersion)"
Info "Windows: $($os.Caption -replace 'Microsoft ', '') ($($os.Version))"
AddRep "Модель: $($script:model); BIOS $($bios.SMBIOSBIOSVersion); $($os.Caption) $($os.Version)"
foreach ($g in $gpus) {
    $st = 'работает'; if ($g.Err -eq 22) { $st = 'ВЫКЛЮЧЕНА' } elseif ($g.Err -ne 0) { $st = "ОШИБКА (код $($g.Err))" }
    $dd = ''; if ($g.Date) { $dd = $g.Date.ToString('dd.MM.yyyy') }
    $line = "$($g.Name): $st; драйвер $($g.Ver) от $dd ($($g.Prov))"
    if ($g.Gen) { $line += "; поколение $($g.Gen)" }
    if ($g.Err -ne 0) { Bad $line } else { Info $line }
    AddRep $line
}
if ($script:isLaptop) { Info 'Тип: ноутбук' } else { Info 'Тип: обычный ПК с монитором' }
if ($intel -and -not $intel.Basic -and $intel.Gen -like 'Sandy*') {
    $oldDrv = $false; try { $oldDrv = ([version]$intel.Ver -lt [version]'9.17.10.4459') } catch {}
    if ($oldDrv) { Bad 'Драйвер Intel старый. Последний для HD 2000/3000 — 9.17.10.4459.' } else { Good 'Драйвер Intel последний для этой видеокарты, новее Intel не выпускала.' }
}
if ($hz) {
    $nat = ''; if ($hz.MaxW -gt 0 -and ($hz.MaxW * $hz.MaxH) -gt ($hz.W * $hz.H)) { $nat = " (монитор может $($hz.MaxW)×$($hz.MaxH))" }
    Info ("Экран: {0}×{1}, {2} Гц{3}" -f $hz.W, $hz.H, $hz.Hz, $nat)
}
if ($hz) { AddRep ("Экран {0}x{1} {2} Гц, 60 Гц есть: {3}" -f $hz.W, $hz.H, $hz.Hz, $hz.Has60) }
Info ("Сбои видеодрайвера за 2 недели: {0} (Intel {1}, NVIDIA {2}, сброс драйвера {3})" -f ($ev.tdr + $ev.nv + $ev.igfx), $ev.igfx, $ev.nv, $ev.tdr)
AddRep ("Сбои видео 14 дней: tdr {0}, nvidia {1}, intel {2}" -f $ev.tdr, $ev.nv, $ev.igfx)
AddRep ("Энергосбережение: адаптивная яркость {0}; DPST Intel {1}; MPO {2}" -f $abrOn, $dpstOn, $mpoOn)

# ---------- Вопросы, которые отличают железо от драйвера ----------
Say 'Три вопроса — они лучше всего отличают железо от драйвера'
$q1 = Ask3 'Мигает ещё ДО Windows — на логотипе при включении или в BIOS?'
if ($script:isLaptop) { $q2 = Ask3 'Мигание меняется, если наклонять крышку или чуть нажать на рамку под экраном?' }
else { $q2 = Ask3 'Мигание меняется, если пошевелить кабель монитора у разъёма?' }
$q3 = Ask3 'Есть полосы или линии, которые стоят на месте и не уходят?'
AddRep "Ответы: до Windows=$q1, от наклона=$q2, полосы=$q3"

if ($q1 -eq 'yes') { Say-Hardware 'Мигает ещё до загрузки Windows, когда драйверов нет вообще.'; Bye }
if ($q2 -eq 'yes') { if ($script:isLaptop) { Say-Hardware 'Мигание зависит от наклона крышки — так бывает при плохом контакте шлейфа.' } else { Say-Hardware 'Мигание зависит от кабеля — плохой контакт или сам кабель.' }; Bye }

# ---------- Нет драйвера / драйвер с ошибкой ----------
$needDriver = $false
if (-not $intel) { Bad 'Видеокарта Intel не найдена совсем.'; $needDriver = $true }
elseif ($intel.Basic) {
    Bad 'Сейчас стоит «простой» драйвер Microsoft вместо драйвера Intel.'
    Info 'Это бывает после удаления драйвера. С ним нет регулировки яркости, а сам он иногда моргает.'
    $a = Ask3 'С этим простым драйвером экран МИГАЕТ?'
    AddRep "На простом драйвере мигает: $a"
    if ($a -eq 'yes') { Say-Hardware 'Мигает даже на простом драйвере Microsoft — значит дело не в драйвере.'; Bye }
    $needDriver = $true
} elseif ($intel.Err -eq 22) {
    Bad 'Видеокарта Intel выключена в Диспетчере устройств.'
    if (Ask 'Включить её?') { Enable-PnpDevice -InstanceId $intel.Id -Confirm:$false -ErrorAction SilentlyContinue; Start-Sleep 4; if ((Dev-Status $intel.Id) -eq 'OK') { Good 'включил' } }
} elseif ($intel.Err -ne 0) { Bad "Драйвер Intel с ошибкой (код $($intel.Err)) — его надо переставить."; $needDriver = $true }

if ($nv -and $nv.Err -ne 0 -and $nv.Err -ne 22) {
    Bad "NVIDIA с ошибкой (код $($nv.Err)). Экран ноутбука работает через Intel, так что мигание обычно не от неё."
    if ($nv.Err -eq 43) { Info 'Код 43 у NVIDIA часто значит, что сам чип болеет (перегрев, «отвал»). Почисти систему охлаждения.' }
}

# ---------- Главная проверка ----------
$verdict = 'soft'
if ($q3 -eq 'yes') { Info 'Про полосы: настройки их не уберут. Если после исправлений полосы останутся — это матрица или шлейф.' }

# ---------- Что исправлю ----------
Say 'Что я исправлю (всё откатывается)'
$plan = @()
if ($needDriver) { $plan += 'driver'; Info 'Поставлю драйвер видеокарты из Центра обновления Windows.' }
if ($oldDrv -and -not $needDriver) { $plan += 'driver'; Info 'Обновлю драйвер Intel из Центра обновления Windows.' }
if ($script:isLaptop -and $dpstOn -and $keys.Count) { $plan += 'dpst'; Info 'Выключу «умную яркость» Intel (DPST) — она часто даёт мигание на таких ноутбуках.' }
if ($abrOn) { $plan += 'abr'; Info 'Выключу адаптивную яркость Windows.' }
if ($newOs -and $mpoOn) { $plan += 'mpo'; Info 'Выключу наложение слоёв (MPO) — известная причина мигания.' }
if ($hz -and $hz.MaxW -gt 0 -and ($hz.MaxW * $hz.MaxH) -gt ($hz.W * $hz.H)) { $plan += 'res'; Info "Разрешение $($hz.W)×$($hz.H) не родное — попробую $($hz.MaxW)×$($hz.MaxH) (не понравится — вернётся через 15 сек)." }
if ($hz -and $hz.Hz -gt 0 -and $hz.Hz -ne 60 -and $hz.Has60) { $plan += 'hz'; Info "Частота экрана $($hz.Hz) Гц — попробую 60 Гц, самую надёжную (вернётся через 15 сек, если что)." }
if (-not $plan.Count) {
    Good 'Все известные причины уже убраны, менять нечего.'
    if ($script:isLaptop) { Info 'Если мигает — проверь внешним монитором (Win+P): скорее всего шлейф или матрица.' } else { Say-Cable }
    AddRep 'Менять нечего'
    Bye
}
if (-not (Ask 'Исправить всё сразу?')) { AddRep 'Отказался от исправлений'; Bye }
if ((Make-RestorePoint) -eq $false) { Bye }
$w = (Get-Date).ToString('s')

# ---------- Экран: родное разрешение и 60 Гц — одним переключением ----------
if (($plan -contains 'res') -or ($plan -contains 'hz')) {
    $nw = $hz.W; $nh = $hz.H; if ($plan -contains 'res') { $nw = $hz.MaxW; $nh = $hz.MaxH }
    $nhz = 0; if (Has60At $nw $nh) { $nhz = 60 }
    if (Set-Res $nw $nh $nhz $true) {
        if (Ask-Timed 'Картинка на экране нормальная?' 15) {
            $script:changes.Add([pscustomobject]@{ k = 'res'; title = "экран (было $($hz.W)×$($hz.H), $($hz.Hz) Гц)"; w = $hz.W; h = $hz.H; hz = $hz.Hz })
            Good ("экран: {0}×{1}{2}" -f $nw, $nh, $(if ($nhz) { ', 60 Гц' } else { '' }))
        } else { $null = Set-Res $hz.W $hz.H $hz.Hz $true; Info 'экран вернул как было' }
    } else { Bad 'Экран поменять не получилось, оставил как было.' }
}

if ($plan -contains 'driver') {
    if (Install-DriverWU) {
        Start-Sleep -Seconds 5
        $gpus = @(Get-Gpus); $keys = @(Get-IntelKeys $gpus)
        if ($script:isLaptop -and $keys.Count -and -not ($plan -contains 'dpst')) { $plan += 'dpst' }
    }
}
if ($plan -contains 'dpst') {
    foreach ($k in $keys) {
        $old = Get-RegDword $k 'FeatureTestControl'
        if ($null -ne $old -and ($old -band 0x10)) { continue }
        $new = 0xF010; if ($null -ne $old) { $new = $old -bor 0x10 }
        try {
            Set-ItemProperty -LiteralPath $k -Name FeatureTestControl -Value $new -Type DWord -ErrorAction Stop
            $script:changes.Add([pscustomobject]@{ k = 'reg'; title = 'умная яркость Intel (DPST)'; path = $k; name = 'FeatureTestControl'; had = ($null -ne $old); old = $(if ($null -ne $old) { $old } else { 0 }) })
            Good 'умная яркость Intel (DPST) выключена'
        } catch { Bad "DPST не выключился: $($_.Exception.Message)" }
    }
}
if ($plan -contains 'abr') {
    $sch = Get-Scheme
    powercfg /setacvalueindex SCHEME_CURRENT $SubVideo $AdaptBr 0 2>$null | Out-Null
    powercfg /setdcvalueindex SCHEME_CURRENT $SubVideo $AdaptBr 0 2>$null | Out-Null
    powercfg /setactive SCHEME_CURRENT 2>$null | Out-Null
    $script:changes.Add([pscustomobject]@{ k = 'pw'; title = 'адаптивная яркость'; scheme = $sch; sub = $SubVideo; set = $AdaptBr; ac = $abr[0]; dc = $abr[1] })
    Good 'адаптивная яркость выключена'
}
if ($plan -contains 'mpo') {
    try {
        if (-not (Test-Path $DwmKey)) { New-Item -Path $DwmKey -Force | Out-Null }
        Set-ItemProperty -LiteralPath $DwmKey -Name OverlayTestMode -Value 5 -Type DWord -ErrorAction Stop
        $script:changes.Add([pscustomobject]@{ k = 'reg'; title = 'наложение слоёв (MPO)'; path = $DwmKey; name = 'OverlayTestMode'; had = ($null -ne $mpo); old = $(if ($null -ne $mpo) { $mpo } else { 0 }) })
        Good 'наложение слоёв (MPO) выключено'
    } catch { Bad "MPO не выключился: $($_.Exception.Message)" }
}
Save-Changes
AddRep ('Изменено: ' + ((@($script:changes) | ForEach-Object { $_.title }) -join ', '))

$needReboot = ($plan -contains 'driver') -or @($script:changes | Where-Object { $_.k -ne 'res' }).Count
if (-not $needReboot -and $script:changes.Count) {
    $a = Ask3 'Экран сейчас МИГАЕТ?'
    AddRep "После настройки мигает: $a"
    if ($a -eq 'no') { Big 'ГОТОВО: МИГАНИЕ УШЛО' 'DarkGreen'; Info 'Отменить: запусти программу снова, пункт «Отменить исправления».' }
    elseif ($a -eq 'yes') { Bad 'Настройки не помогли.'; if (Ask 'Вернуть экран как было?') { Undo-Ekran }; if ($script:isLaptop) { Say-Hardware 'Драйвер и настройки в порядке.' } else { Say-Cable } }
    Bye
}
if ($needReboot) {
    $reg = Register-After
    Big 'ГОТОВО. ТЕПЕРЬ ПЕРЕЗАГРУЗИ КОМПЬЮТЕР' 'DarkGreen'
    Info 'Часть настроек включается только после перезагрузки.'
    if ($reg) { Info 'После входа в Windows я сам спрошу, ушло ли мигание. Не ушло — верну всё как было одним «да».' }
    else { Info 'После перезагрузки запусти эту программу снова и скажи, ушло ли мигание.' }
    if (Ask 'Перезагрузить сейчас?') { try { Send-Report } catch {}; Restart-Computer -Force; exit }
}
Bye
