# Сборщик «Флешки мастера» в один клик.
# Запускать на любом ПК с Windows 10/11 и интернетом (файл СОБРАТЬ_ФЛЕШКУ.cmd).
# Всё скачивается только с официальных сайтов. Без активаторов и взломов.
# Внутренние диски компьютера не трогает: работает только с USB-флешкой, которую ты выберешь.

param([string]$Target, [switch]$Refresh)   # -Target X:\ — докачать недостающее на готовую флешку, без выбора диска и Ventoy; -Refresh — ещё и обновить то, что устарело
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

# --- права администратора ---
$me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    $arg = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    if ($Target) { $arg += " -Target `"$Target`"" }; if ($Refresh) { $arg += ' -Refresh' }
    if ([Environment]::OSVersion.Version.Major -ge 10 -and (Test-Path "$env:SystemRoot\System32\conhost.exe")) {
        try { Start-Process "$env:SystemRoot\System32\conhost.exe" -Verb RunAs -ArgumentList ("powershell.exe " + $arg) -ErrorAction Stop }
        catch { Start-Process powershell.exe -Verb RunAs -ArgumentList $arg }
    } else { Start-Process powershell.exe -Verb RunAs -ArgumentList $arg }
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
if ($env:MK_GUI -eq '1') { . (Join-Path $PSScriptRoot 'Gui-Mode.ps1') }
$Host.UI.RawUI.WindowTitle = 'Сборка флешки мастера'
Set-Look; Banner 'Сборка флешки'
$kit = Split-Path $PSScriptRoot -Parent   # набор лежит уровнем выше папки MASTER (как на флешке)
# Собирать и обновлять можно только с флешки мастера (на ней лежит ключ MASTER\_owner.key). Чужие флешки не трогаю.
if (-not (Test-Path (Join-Path $PSScriptRoot '_owner.key'))) { Write-Host ''; Write-Host 'Сборка и обновление работают только с флешки мастера. Ничего не тронуто.' -ForegroundColor Red; Read-Host 'Нажми Enter, чтобы закрыть'; exit 1 }
# Временные файлы: при докачке с ПК клиента — на флешке; в конце папка удаляется, журналов на ПК нет
if ($Target) { $tmp = Join-Path $Target 'MASTER\_temp' } else { $tmp = Join-Path $env:TEMP 'MasterUSB' }
New-Item -ItemType Directory -Force -Path $tmp | Out-Null
function Drop-Tmp { if ($tmp -and (Test-Path -LiteralPath $tmp)) { Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue } }
$summary = New-Object System.Collections.Generic.List[string]
$script:replaced = New-Object System.Collections.Generic.List[string]
function Replaced([string]$name, [string]$why) {
    Write-Host "   ! $name — $why. Качаю заново, старый не удаляю: он уйдёт в «_Старое_можно_удалить»." -ForegroundColor Yellow
    $script:replaced.Add("$name ($why)")
}
# Старые и битые файлы не удаляю: переношу в «_Старое_можно_удалить» в корне флешки (место не тратится, это тот же диск).
# Удаляется только своё временное: .part, папка _temp.
function Park-Old([string]$path) {
    if (-not $path -or -not (Test-Path -LiteralPath $path)) { return }
    if ($tmp -and $path -like "$tmp*") { Remove-Item -LiteralPath $path -Force -Recurse -ErrorAction SilentlyContinue; return }   # своё временное
    $root = Split-Path -Path $path -Qualifier; if (-not $root) { return }
    $old = Join-Path "$root\" '_Старое_можно_удалить'
    New-Item -ItemType Directory -Force -Path $old | Out-Null
    $name = Split-Path $path -Leaf; $dest = Join-Path $old $name; $n = 1
    while (Test-Path -LiteralPath $dest) { $dest = Join-Path $old ("{0}_{1}" -f $n, $name); $n++ }
    Move-Item -LiteralPath $path -Destination $dest -ErrorAction Stop
}

$script:stepN = 0; $script:stepMax = 11
function Say([string]$t)  {
    Write-Host ''; Write-Host "== $t" -ForegroundColor Cyan
    if ($env:MK_GUI -eq '1') {   # полоска в окне Tunevo: какой шаг из скольких
        if ($t -eq 'ИТОГ') { Progress $script:stepMax $script:stepMax 'Готово' }
        else { $script:stepN++; if ($script:stepN -gt $script:stepMax) { $script:stepMax = $script:stepN }; Progress $script:stepN $script:stepMax $t }
    }
}
function Ok([string]$t)   { Write-Host "   OK: $t" -ForegroundColor Green; $summary.Add("OK: $t") }
function Warn([string]$t) { Write-Host "   ! $t" -ForegroundColor Yellow; $summary.Add("НЕ ВЫШЛО: $t") }
function Info([string]$t) { Write-Host "   $t" }
function Stop-Build([string]$t) {
    Write-Host ''; Write-Host $t -ForegroundColor Red
    Drop-Tmp; Read-Host 'Нажми Enter, чтобы закрыть'; exit 1
}

function Get-Page([string]$url) {
    try { return (Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 60).Content } catch { return '' }
}
function Get-GhLatest([string]$repo) {
    try { return Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases/latest" -TimeoutSec 60 } catch { return $null }
}
function Get-AssetSha($asset) {
    if ($asset.digest -and ($asset.digest -match '^sha256:([0-9a-fA-F]{64})$')) { return $Matches[1] }
    return ''
}
function Test-Sha([string]$file, [string]$sha) {
    if (-not $sha) { return $true }
    Info 'Проверяю контрольную сумму (может занять пару минут)...'
    $h = (Get-FileHash -Path $file -Algorithm SHA256).Hash
    return ($h -eq $sha.ToUpper())
}
function Remove-Old([string]$dir, [string[]]$patterns, [string]$keepPath) {
    $old = @(foreach ($pt in $patterns) { Get-ChildItem $dir -Filter $pt -File -ErrorAction SilentlyContinue }) | Where-Object { $_.FullName -ne $keepPath }
    if (-not $old.Count) { return }
    foreach ($o in $old) { try { Park-Old $o.FullName } catch {} }
    Info ('Старые версии перенёс в «_Старое_можно_удалить» (новая уже скачана): ' + (($old | ForEach-Object { $_.Name }) -join ', '))
    Info 'Когда понадобится место на флешке, удали эту папку сам.'
}
function Get-FreeGB { return [math]::Round((Get-Volume -DriveLetter $script:L).SizeRemaining / 1GB, 1) }
function Has-Space([double]$needGB, [string]$what) {
    $free = Get-FreeGB
    if ($free -lt ($needGB + 0.5)) { Warn "$what пропущен: нужно около $needGB ГБ, свободно $free ГБ"; return $false }
    return $true
}

function Get-RemoteSize([string]$url) {
    $h = & curl.exe -sIL --connect-timeout 30 $url 2>$null
    $len = 0
    foreach ($line in $h) { if ("$line" -match '^(?i)content-length:\s*(\d+)') { $len = [int64]$Matches[1] } }
    return $len
}

# Скачивание с докачкой: если связь оборвалась, продолжит с того же места.
function Get-File([string]$url, [string]$dest, [string]$sha = '') {
    if (Test-Path $dest) {
        $nm = Split-Path $dest -Leaf
        if ($sha) {
            if (Test-Sha $dest $sha) { Info "Уже скачан и проверен: $nm"; return $true }
            Replaced $nm 'битый или старый (контрольная сумма не совпала)'
        } else {
            $remote = Get-RemoteSize $url
            $len = (Get-Item $dest).Length
            if ($len -gt 0 -and ($remote -le 0 -or $remote -eq $len)) { Info "Уже скачан: $nm"; return $true }
            Replaced $nm "недокачан или есть новее (размер $len из $remote байт)"
        }
        $script:oldDest = $true   # старый файл пока остаётся на месте: заменю, только когда новый скачается и пройдёт проверку
    } else { $script:oldDest = $false }
    $part = "$dest.part"
    $httpErr = 0
    for ($i = 1; $i -le 40; $i++) {
        $cp = @(); if ($env:MK_GUI -eq '1') { $cp = @('-#') }
        & curl.exe @cp -L --fail -C - --retry 5 --retry-delay 5 --connect-timeout 30 -o $part $url
        $rc = $LASTEXITCODE
        if ($rc -eq 0) { break }
        if ($rc -eq 33 -or $rc -eq 36) { Remove-Item $part -Force -ErrorAction SilentlyContinue }
        if ($rc -eq 22) {
            # 416 = файл уже докачан целиком; другие ошибки сайта не повторяем бесконечно
            $remote = Get-RemoteSize $url
            if ((Test-Path $part) -and $remote -gt 0 -and (Get-Item $part).Length -eq $remote) { $rc = 0; break }
            $httpErr++
            if ($httpErr -ge 3) { Write-Host '   Сайт отвечает ошибкой, пропускаю.' -ForegroundColor Yellow; break }
        }
        Write-Host "   Связь оборвалась (код $rc). Попытка $i из 40, продолжу через 15 секунд..." -ForegroundColor Yellow
        Start-Sleep -Seconds 15
    }
    if ($rc -ne 0) { if ($script:oldDest) { Info 'Старый файл остался на месте.' }; return $false }
    if (-not (Test-Sha $part $sha)) {
        Warn "Контрольная сумма не совпала: $(Split-Path $dest -Leaf). Недокачанный кусок убрал, запусти сборку ещё раз."
        Remove-Item $part -Force; return $false
    }
    if (Test-Path -LiteralPath $dest) { try { Park-Old $dest } catch { Warn "Не смог убрать старый $(Split-Path $dest -Leaf): $($_.Exception.Message). Новый лежит рядом: $part"; return $false } }
    Move-Item -LiteralPath $part -Destination $dest -Force
    return $true
}

Write-Host 'СБОРКА ФЛЕШКИ МАСТЕРА' -ForegroundColor White
Write-Host 'Всё качается с официальных сайтов. Флешка будет очищена только если на ней ещё нет Ventoy.'

# ---------- 0. проверки ----------
if (-not (Test-Path (Join-Path $kit 'ventoy')) -or -not (Test-Path (Join-Path $kit 'MASTER'))) { Stop-Build 'Набор неполный (нет папок ventoy и MASTER). Распакуй архив целиком и запусти снова.' }
if (-not (Get-Command curl.exe -ErrorAction SilentlyContinue)) { Stop-Build 'В этой Windows нет curl.exe. Нужна Windows 10 (версия 1803 или новее) или Windows 11.' }
if (-not (Get-Page 'http://www.msftconnecttest.com/connecttest.txt')) { Stop-Build 'Нет интернета. Подключи интернет и запусти снова.' }

# на готовой флешке язык и Windows 10 видно по уже скачанным образам — лишний раз не спрашиваю
$hw = @(); if ($Target) { $hw = @(Get-ChildItem (Join-Path $Target 'ISO\Windows') -Filter 'Windows1*_x64_*.iso' -File -ErrorAction SilentlyContinue) }
if ($hw.Count) { if ($hw[0].Name -match '_uk\.iso$') { $winLang = 'Ukrainian'; $lc = 'uk' } else { $winLang = 'Russian'; $lc = 'ru' } }
else {
    $ans = Read-Host 'Язык Windows на флешке: 1 — русский, 2 — украинский [1]'
    if ($ans -eq '2') { $winLang = 'Ukrainian'; $lc = 'uk' } else { $winLang = 'Russian'; $lc = 'ru' }
}
if (@($hw | Where-Object { $_.Name -like 'Windows10_*' }).Count) { $want10 = $true }
else {
    $ans = Read-Host 'Качать ещё и Windows 10 для старых ПК? (д/н) [д]'
    if ($ans -match '^(н|n)$') { $want10 = $false } else { $want10 = $true }
}

if ($Target) {
    $script:L = $Target.Substring(0, 1).ToUpper()
    $disk = $null; try { $disk = Get-Disk -Number (Get-Partition -DriveLetter $script:L -ErrorAction Stop).DiskNumber -ErrorAction Stop } catch {}
    if ($Refresh) { Say 'Обновление флешки'; Info 'Ничего не стираю и Ventoy не трогаю. Докачиваю, чего нет, и меняю устаревшее: старое убираю только когда новое скачано и проверено.' }
    else { Say 'Докачка недостающего'; Info 'Ничего не стираю и Ventoy не трогаю — только докачиваю то, чего нет.' }
} else {
# ---------- 1. выбор флешки ----------
Say 'Шаг 1. Выбери флешку'
$usb = @(Get-Disk | Where-Object { $_.BusType -eq 'USB' -and -not $_.IsBoot -and -not $_.IsSystem })
if ($usb.Count -eq 0) { Stop-Build 'USB-флешка не найдена. Вставь флешку и запусти снова.' }
foreach ($d in $usb) {
    $vt = @(Get-Partition -DiskNumber $d.Number -ErrorAction SilentlyContinue | Get-Volume -ErrorAction SilentlyContinue | Where-Object { $_.FileSystemLabel -eq 'Ventoy' })
    $mark = ''; if ($vt.Count) { $mark = '  [уже флешка мастера / Ventoy]' }
    Write-Host ("   {0}) {1}  {2:N0} ГБ{3}" -f $d.Number, $d.FriendlyName, ($d.Size / 1GB), $mark)
}
Write-Host '   Внешние USB-диски тоже попадают в список. Смотри на название и размер!' -ForegroundColor Yellow
$num = Read-Host 'Введи номер флешки'
$disk = $usb | Where-Object { "$($_.Number)" -eq "$num".Trim() } | Select-Object -First 1
if (-not $disk) { Stop-Build 'Такого номера нет в списке. Ничего не тронуто.' }
$sizeGB = [math]::Round($disk.Size / 1GB)
$hasVentoy = [bool](Get-Partition -DiskNumber $disk.Number -ErrorAction SilentlyContinue | Get-Volume -ErrorAction SilentlyContinue | Where-Object { $_.FileSystemLabel -eq 'Ventoy' })

$myDisk = $null; try { $myDisk = (Get-Partition -DriveLetter $PSScriptRoot[0] -ErrorAction Stop).DiskNumber } catch {}
if (-not $hasVentoy -and "$myDisk" -eq "$($disk.Number)") { Stop-Build 'Сборка запущена с этой же флешки, а её надо один раз стереть. Скопируй всю папку набора на компьютер (например, на Рабочий стол) и запусти «СОБРАТЬ_ФЛЕШКУ.cmd» оттуда.' }
if ($hasVentoy) {
    Write-Host "   На флешке уже есть Ventoy. Ничего стирать не буду, только обновлю и докачаю." -ForegroundColor Green
} else {
    Write-Host ''
    Write-Host "   ВНИМАНИЕ: всё на диске «$($disk.FriendlyName)» ($sizeGB ГБ) будет СТЁРТО." -ForegroundColor Red
    Write-Host '   Это один раз. Потом флешка больше не стирается.' -ForegroundColor Red
    if ($sizeGB -gt 300) { Write-Host '   Диск большой — точно ли это флешка, а не внешний жёсткий диск с файлами?' -ForegroundColor Red }
    $c = Read-Host 'Чтобы продолжить, напиши слово ДА'
    if ($c -ine 'ДА' -and $c -ine 'LF') { Stop-Build 'Отменено. Ничего не тронуто.' }
}
if ($sizeGB -lt 30) { Warn "Флешка маленькая ($sizeGB ГБ). Влезет только часть. Лучше 64-128 ГБ." }

# ---------- 2. Ventoy ----------
Say 'Шаг 2. Ventoy (меню флешки)'
$doVentoy = $true
if ($hasVentoy) {
    Info 'Ventoy на флешке уже есть. Файлы на флешке его обновление не трогает, но обычно оно не нужно.'
    $a = Read-Host 'Обновить Ventoy до последней версии? (д/н, Enter = нет)'
    $doVentoy = ($a -match '^(д|Д|l|L|y|Y)')
}
if ($doVentoy) {
$rel = Get-GhLatest 'ventoy/Ventoy'
$asset = $null
if ($rel) { $asset = $rel.assets | Where-Object { $_.name -match '-windows\.zip$' } | Select-Object -First 1 }
if (-not $asset) { Stop-Build 'Не получилось узнать последнюю версию Ventoy на GitHub. Попробуй позже.' }
$vzip = Join-Path $tmp $asset.name
if (-not (Get-File $asset.browser_download_url $vzip (Get-AssetSha $asset))) { Stop-Build 'Не скачался Ventoy.' }
$vdir = Join-Path $tmp 'ventoy'
if (Test-Path $vdir) { Remove-Item $vdir -Recurse -Force }
Expand-Archive -Path $vzip -DestinationPath $vdir -Force
$v2d = Get-ChildItem -Path $vdir -Recurse -Filter 'Ventoy2Disk.exe' | Sort-Object { $_.FullName.Length } | Select-Object -First 1
if (-not $v2d) { Stop-Build 'В архиве Ventoy нет Ventoy2Disk.exe.' }
$vwork = $v2d.DirectoryName
Remove-Item (Join-Path $vwork 'cli_done.txt') -ErrorAction SilentlyContinue
if ($hasVentoy) { $cmd = "VTOYCLI /U /PhyDrive:$($disk.Number)" } else { $cmd = "VTOYCLI /I /PhyDrive:$($disk.Number)" }
Info "Запускаю Ventoy $($rel.tag_name)..."
Start-Process -FilePath $v2d.FullName -ArgumentList $cmd -WorkingDirectory $vwork -Wait
$done = Get-Content (Join-Path $vwork 'cli_done.txt') -ErrorAction SilentlyContinue
if ("$done".Trim() -ne '0') { Stop-Build "Ventoy не смог записать флешку. Подробности: $vwork\cli_log.txt" }
Ok "Ventoy $($rel.tag_name) на флешке"
} else { Info 'Ventoy не трогаю.'; Ok 'Ventoy (оставлен как был)' }

# ищем букву флешки
$script:L = $null
for ($i = 0; $i -lt 30 -and -not $script:L; $i++) {
    Start-Sleep -Seconds 2
    Update-HostStorageCache -ErrorAction SilentlyContinue
    foreach ($p in @(Get-Partition -DiskNumber $disk.Number -ErrorAction SilentlyContinue)) {
        $v = Get-Volume -Partition $p -ErrorAction SilentlyContinue
        if ($v -and $v.FileSystemLabel -eq 'Ventoy') {
            if (-not $p.DriveLetter -or $p.DriveLetter -eq [char]0) { $p | Add-PartitionAccessPath -AssignDriveLetter -ErrorAction SilentlyContinue; continue }
            $script:L = "$($p.DriveLetter)"
        }
    }
}
if (-not $script:L) { Stop-Build 'Флешка записана, но Windows не дала ей букву. Вытащи и вставь флешку, потом запусти сборку снова (стирать уже не будет).' }
}
$D = "$($script:L):\"
Info "Флешка: $D  свободно $(Get-FreeGB) ГБ"

# ---------- 3. файлы набора ----------
Say 'Шаг 3. Файлы набора (меню, автоустановка, скрипты)'
# Копируются только новые и изменённые файлы. Одинаковые пропускаются.
# Твои настройки (programs.txt, ventoy.json, windows-auto.xml) не перезаписываются, если уже есть на флешке.
$keep = 'programs.txt', 'ventoy.json', 'windows-auto.xml', 'windows-light.xml'
$sameKit = ($kit.TrimEnd('\') -eq $D.TrimEnd('\'))
if ($sameKit) { $rcOut = @(); $rc = 0; Info 'Сборка запущена с самой флешки — файлы набора уже на месте.' }
else { $rcOut = robocopy "$kit" "$D" /E /XF $keep /XD '_Старое_можно_удалить' '_Данные_ПК' '_temp' 'src' /R:2 /W:2 /NDL /NJH /NJS /NP /NS /NC; $rc = $LASTEXITCODE }
$changed = @($rcOut | ForEach-Object { "$_".Trim() } | Where-Object { $_ })
foreach ($k in Get-ChildItem $kit -Recurse -File | Where-Object { -not $sameKit -and $keep -contains $_.Name }) {
    $target = Join-Path $D $k.FullName.Substring($kit.TrimEnd('\').Length + 1)
    if (-not (Test-Path $target)) { New-Item -ItemType Directory -Force -Path (Split-Path $target) | Out-Null; Copy-Item $k.FullName $target; $changed += $k.Name }
    else { Info "Твою настройку $($k.Name) оставляю как есть." }
}
# в старый ventoy.json добавляю вариант «облегчённая», остальное не трогаю
$vj = Join-Path $D 'ventoy\ventoy.json'
if (Test-Path $vj) {
    $t = Get-Content $vj -Raw -Encoding UTF8
    if ($t -notmatch 'windows-light\.xml' -and $t -match '"/ventoy/script/windows-auto\.xml"') {
        $t = $t -replace '"/ventoy/script/windows-auto\.xml"', ('"/ventoy/script/windows-auto.xml",' + "`r`n" + '                "/ventoy/script/windows-light.xml"')
        [IO.File]::WriteAllText($vj, $t, (New-Object Text.UTF8Encoding($false)))
        Info 'В меню установки добавлен вариант «облегчённая Windows».'
    }
}
if ($rc -lt 8) {
    if ($changed.Count) { Ok "файлы набора: добавлено или обновлено $($changed.Count)"; foreach ($c in $changed) { Info "  + $(Split-Path $c -Leaf)" } }
    else { Ok 'файлы набора: всё уже свежее' }
} else { Warn "копирование файлов набора (код $rc)" }
foreach ($sub in 'ISO\Windows', 'ISO\Rescue', 'MASTER\SDIO', 'MASTER\Soft', 'MASTER\Tools') { New-Item -ItemType Directory -Force -Path (Join-Path $D $sub) | Out-Null }
$isoWin = Join-Path $D 'ISO\Windows'
$isoRes = Join-Path $D 'ISO\Rescue'

# ---------- 4. Windows ----------
$fido = Join-Path $tmp 'Fido.ps1'
Remove-Item $fido -Force -ErrorAction SilentlyContinue   # всегда свежий Fido
# Проверка образа Windows: открываю ISO и смотрю, есть ли внутри установочные файлы.
function Test-WinIso([string]$file) {
    if ((Get-Item $file).Length -lt 2.5GB) { return $false }
    $ok = $false
    try {
        $img = Mount-DiskImage -ImagePath $file -PassThru -ErrorAction Stop
        $vol = $img | Get-Volume -ErrorAction SilentlyContinue
        if ($vol -and $vol.DriveLetter) {
            $r = "$($vol.DriveLetter):\sources"
            $ok = (Test-Path "$r\install.wim") -or (Test-Path "$r\install.esd")
        } else { $ok = $true }   # Windows не дала букву — проверить нельзя, не трогаю
    } catch {
        # открыть не вышло: «повреждён» — значит битый; иначе (нет команды, файл занят) проверить нельзя — не трогаю
        $ok = -not ("$($_.Exception.Message)" -match '(?i)corrupt|damaged|повреж|пошкодж')
    }
    finally { Dismount-DiskImage -ImagePath $file -ErrorAction SilentlyContinue | Out-Null }
    return $ok
}
function Get-WinIso([string]$ver, [string]$name, [double]$needGB) {
    Say "Windows $ver ($winLang)"
    $dest = Join-Path $isoWin $name
    $upd = $false
    if (Test-Path $dest) {
        Info 'Уже есть на флешке, проверяю образ...'
        if (Test-WinIso $dest) { if (-not $Refresh) { Ok "Windows $ver (проверен)"; return }; $upd = $true }
        else { Replaced $name 'образ битый или недокачан'; try { Park-Old $dest } catch { Warn "Windows ${ver}: не смог перенести старый образ, оставил как есть."; return } }
    }
    if (-not $upd -and -not (Has-Space $needGB "Windows $ver")) { return }
    if (-not (Test-Path $fido)) {
        if (-not (Get-File 'https://raw.githubusercontent.com/pbatard/Fido/master/Fido.ps1' $fido)) { Warn "Windows ${ver}: не скачался помощник Fido"; return }
    }
    Info 'Спрашиваю у Microsoft ссылку на официальный образ (через Fido)...'
    $out = & (Join-Path $PSHOME 'powershell.exe') -NoProfile -ExecutionPolicy Bypass -File $fido -Win $ver -Rel Latest -Ed Pro -Lang $winLang -Arch x64 -GetUrl 2>&1
    $url = $out | ForEach-Object { "$_".Trim() } | Where-Object { $_ -match '^https://' } | Select-Object -Last 1
    if (-not $url) {
        Warn "Windows ${ver}: Microsoft не дал ссылку автоматически. Скачай ISO вручную с microsoft.com/software-download и положи в $isoWin"
        Info ($out -join ' ')
        return
    }
    if ($upd) {   # обновить: новую качаю рядом, старую убираю только после проверки новой
        $rs = Get-RemoteSize $url
        if ($rs -le 0 -or $rs -eq (Get-Item $dest).Length) { Ok "Windows $ver (уже свежая)"; return }
        Info "У Microsoft есть новее. Качаю рядом ($([math]::Round($rs / 1GB, 1)) ГБ), старая пока остаётся."
        $nw = Join-Path $isoWin ('new_' + $name)
        if (-not (Test-Path "$nw.part") -and -not (Has-Space ($rs / 1GB) "Новая Windows $ver")) { Info 'Старая версия осталась на флешке.'; return }
        if (Get-File $url $nw) {
            if (Test-WinIso $nw) {
                try { Park-Old $dest; Move-Item -LiteralPath $nw -Destination $dest -Force; Ok "Windows $ver обновлена (старая — в «_Старое_можно_удалить»)" }
                catch { Warn "Windows ${ver}: новая скачана ($nw), но старую убрать не смог. Обе на месте." }
            }
            else { Remove-Item $nw -Force; Warn "Windows ${ver}: новый образ оказался битым, оставил старый" }
        } else { Warn "Windows ${ver}: новая не докачалась, старая на месте. Нажми «Обновить всё» ещё раз — продолжит с места обрыва." }
        return
    }
    if (Get-File $url $dest) {
        if (Test-WinIso $dest) { Ok "Windows $ver" }
        else { Remove-Item $dest -Force; Warn "Windows ${ver}: скачанный образ оказался битым, удалён. Запусти сборку ещё раз." }
    } else { Warn "Windows ${ver}: не докачался, запусти сборку ещё раз (продолжит с места обрыва)" }
}
Get-WinIso '11' "Windows11_x64_$lc.iso" 8

# ---------- 5. Hiren's BootCD PE ----------
Say "Hiren's BootCD PE (ремонт, спасение файлов)"
if (Has-Space 4.3 "Hiren's BootCD PE") {
    $pg = Get-Page 'https://www.hirensbootcd.org/download/'
    $sha = ''; if ($pg -match '(?i)sha-?256[^0-9a-f]{0,200}([0-9a-f]{64})') { $sha = $Matches[1] }
    if (-not $sha) { Info 'Контрольную сумму на сайте не нашёл, проверка пропущена.' }
    if (Get-File 'https://www.hirensbootcd.org/files/HBCD_PE_x64.iso' (Join-Path $isoRes 'HBCD_PE_x64.iso') $sha) { Ok "Hiren's BootCD PE" } else { Warn "Hiren's BootCD PE не скачался" }
}

# ---------- 6. Memtest86+ ----------
Say 'Memtest86+ (проверка памяти)'
if (Has-Space 0.1 'Memtest86+') {
    $pg = Get-Page 'https://memtest.org/'
    if ($pg -match '(download/v[0-9.]+/)(mt86plus_[0-9.]+_x86_64\.iso\.zip)') {
        $base = 'https://memtest.org/' + $Matches[1]; $zn = $Matches[2]
        $sums = Get-Page ($base + 'sha256sum.txt'); $sha = ''
        if ($sums -match "([0-9a-fA-F]{64})\s+\*?$([regex]::Escape($zn))") { $sha = $Matches[1] }
        $mtIso = Join-Path $isoRes ($zn -replace '\.zip$', '')
        if ((Test-Path $mtIso) -and (Get-Item $mtIso).Length -lt 1MB) { Replaced (Split-Path $mtIso -Leaf) 'файл повреждён'; try { Park-Old $mtIso } catch {} }
        if (Test-Path $mtIso) { Info 'Эта версия уже на флешке.'; Ok 'Memtest86+' }
        else {
            $z = Join-Path $tmp $zn
            if (Get-File ($base + $zn) $z $sha) {
                $x = Join-Path $tmp 'memtest'; if (Test-Path $x) { Remove-Item $x -Recurse -Force }
                Expand-Archive -Path $z -DestinationPath $x -Force
                Get-ChildItem $x -Recurse -Filter *.iso | Select-Object -First 1 | Copy-Item -Destination $mtIso -Force
                Ok 'Memtest86+'
                Remove-Old $isoRes 'Memtest86plus.iso', 'mt86plus_*.iso' $mtIso
            } else { Warn 'Memtest86+ не скачался' }
        }
    } else { Warn 'Memtest86+: не нашёл ссылку на memtest.org' }
}

# ---------- 7. Драйверы: Snappy Driver Installer Origin ----------
Say 'Snappy Driver Installer Origin (драйверы)'
$sdioDir = Join-Path $D 'MASTER\SDIO'
$sdioExe = Get-ChildItem $sdioDir -Filter 'SDIO_x64*.exe' -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
if ($sdioExe -and ($sdioExe.Length -lt 500KB -or (Get-AuthenticodeSignature $sdioExe.FullName).Status -eq 'HashMismatch')) {
    Replaced $sdioExe.Name 'программа повреждена'; try { Park-Old $sdioExe.FullName } catch {}; $sdioExe = $null
}
$sdioMark = Join-Path $sdioDir '_version.txt'; $getSdio = -not $sdioExe; $pg = ''
if ($sdioExe -and $Refresh) {   # обновить: есть ли новее (паки драйверов не трогаю)
    $pg = Get-Page 'https://www.glenn.delahoy.com/snappy-driver-installer-origin/'
    $cur = ''; if (Test-Path $sdioMark) { $cur = (Get-Content $sdioMark -Raw).Trim() }
    if ($pg -match '(downloads/sdio/(SDIO_[0-9.]+\.zip))' -and $cur -ne $Matches[2]) { $getSdio = $true; Info 'Есть новая версия SDIO, обновляю. Паки драйверов остаются.' }
}
if ($getSdio) {
    if (-not $pg) { $pg = Get-Page 'https://www.glenn.delahoy.com/snappy-driver-installer-origin/' }
    if ($pg -match '(downloads/sdio/SDIO_[0-9.]+\.zip)') {
        $z = Join-Path $tmp (Split-Path $Matches[1] -Leaf)
        if (Get-File ('https://www.glenn.delahoy.com/' + $Matches[1]) $z) {
            $x = Join-Path $tmp 'sdio'; if (Test-Path $x) { Remove-Item $x -Recurse -Force }
            Expand-Archive -Path $z -DestinationPath $x -Force
            $src = $x
            $top = @(Get-ChildItem $x)
            if ($top.Count -eq 1 -and $top[0].PSIsContainer) { $src = $top[0].FullName }
            robocopy "$src" "$sdioDir" /E /R:2 /W:2 /NFL /NDL /NJH /NJS /NP | Out-Null
            $sdioExe = Get-ChildItem $sdioDir -Filter 'SDIO_x64*.exe' -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
            try { Set-Content -Path $sdioMark -Value (Split-Path $z -Leaf) -Encoding ASCII } catch {}
            if ($sdioExe) { Ok 'SDIO (программа)' } else { Warn 'SDIO распакован, но SDIO_x64 не найден' }
        } else { Warn 'SDIO не скачался' }
    } else { Warn 'SDIO: не нашёл ссылку на сайте glenn.delahoy.com' }
} else { Info 'SDIO уже на флешке.'; Ok 'SDIO (программа)' }

# ---------- 8. Программы ----------
Say 'Программы для установки без интернета'
if (Get-Command winget -ErrorAction SilentlyContinue) {
    if (Has-Space 1.5 'Программы') {
        & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $D 'MASTER\Download-Soft.ps1')
        Ok 'программы (подробности выше)'
    }
} else { Warn 'Программы: на этом ПК нет winget. Они поставятся через интернет уже на ПК клиента.' }

# ---------- 9. остальное, если хватает места ----------
if ($want10) { Get-WinIso '10' "Windows10_x64_$lc.iso" 7 }

Say 'SystemRescue (Linux-набор: TestDisk, GParted, ddrescue)'
if (Has-Space 1.4 'SystemRescue') {
    $pg = Get-Page 'https://www.system-rescue.org/Download/'
    if ($pg -match 'releases/([0-9.]+)/systemrescue-[0-9.]+-amd64\.iso') {
        $v = $Matches[1]; $n = "systemrescue-$v-amd64.iso"
        $shaTxt = Get-Page "https://www.system-rescue.org/releases/$v/$n.sha256"; $sha = ''
        if ($shaTxt -match '([0-9a-fA-F]{64})') { $sha = $Matches[1] }
        if (Get-File "https://fastly-cdn.system-rescue.org/releases/$v/$n" (Join-Path $isoRes $n) $sha) { Ok "SystemRescue $v"; Remove-Old $isoRes 'systemrescue-*.iso' (Join-Path $isoRes $n) } else { Warn 'SystemRescue не скачался' }
    } else { Warn 'SystemRescue: не нашёл ссылку на сайте' }
}

Say 'Rescuezilla (клонирование на новый SSD, резервные копии)'
if (Has-Space 1.7 'Rescuezilla') {
    $r = Get-GhLatest 'rescuezilla/rescuezilla'
    $a = $null; if ($r) { $a = $r.assets | Where-Object { $_.name -match '64bit.*\.iso$' } | Select-Object -First 1 }
    if ($a) {
        if (Get-File $a.browser_download_url (Join-Path $isoRes $a.name) (Get-AssetSha $a)) { Ok "Rescuezilla $($r.tag_name)"; Remove-Old $isoRes 'rescuezilla-*.iso' (Join-Path $isoRes $a.name) } else { Warn 'Rescuezilla не скачался' }
    } else { Warn 'Rescuezilla: не нашёл файл на GitHub' }
}

# ---------- 10. паки драйверов (одно нажатие) ----------
Say 'Паки драйверов для SDIO'
if ($sdioExe -and (-not $Target -or ((Read-Host 'Открыть SDIO, чтобы скачать паки драйверов? (д/н)') -match '^(д|Д|l|L|y|Y)'))) {
    $free = Get-FreeGB
    Write-Host "   Свободно на флешке: $free ГБ." -ForegroundColor White
    Write-Host '   Сейчас откроется окно SDIO. В нём ТОЛЬКО скачиваем драйверы, на этот ПК ничего не ставим:' -ForegroundColor White
    if ($free -ge 50) { Write-Host '     места хватает → выбери скачать ВСЕ драйверпаки (около 40 ГБ).' -ForegroundColor Green }
    else { Write-Host '     места мало → выбери только сетевые драйверы (LAN/WLAN), остальное SDIO докачает у клиента.' -ForegroundColor Yellow }
    Write-Host '   Когда скачивание закончится, просто закрой окно SDIO.'
    Read-Host 'Нажми Enter, чтобы открыть SDIO'
    Start-Process -FilePath $sdioExe.FullName -WorkingDirectory $sdioDir -Wait
    Ok 'SDIO открывался для скачивания драйверов'
}

# ---------- лишняя буква служебного раздела Ventoy ----------
try {
    foreach ($p in Get-Partition -DiskNumber $disk.Number -ErrorAction SilentlyContinue) {
        $pv = $p | Get-Volume -ErrorAction SilentlyContinue
        if ($pv -and $pv.FileSystemLabel -eq 'VTOYEFI' -and $p.DriveLetter -and $p.DriveLetter -ne [char]0) {
            Remove-PartitionAccessPath -DiskNumber $disk.Number -PartitionNumber $p.PartitionNumber -AccessPath "$($p.DriveLetter):\" -ErrorAction Stop
            Info "Убрал лишний диск $($p.DriveLetter): (служебная часть Ventoy)."
        }
    }
} catch {}

# ---------- итог ----------
Say 'ИТОГ'
foreach ($r in $script:replaced) { $summary.Add("ЗАМЕНЁН битый файл: $r") }
$summary | ForEach-Object { if ($_ -like 'OK*' -or $_ -like 'ЗАМЕН*') { Write-Host "   $_" -ForegroundColor Green } else { Write-Host "   $_" -ForegroundColor Yellow } }
Write-Host ''
Write-Host "Свободно на флешке: $(Get-FreeGB) ГБ. Итог записан на флешку: MASTER\Отчёт_сборки.txt"
Write-Host 'Если что-то не скачалось, просто запусти сборку ещё раз: флешка не сотрётся, скачанное не потеряется.' -ForegroundColor White
Write-Host 'Готово. Флешку можно вынимать (лучше через «Безопасное извлечение»).' -ForegroundColor Green
$summary | Set-Content -Path (Join-Path $D 'MASTER\Отчёт_сборки.txt') -Encoding UTF8
Drop-Tmp
Read-Host 'Нажми Enter, чтобы закрыть'
