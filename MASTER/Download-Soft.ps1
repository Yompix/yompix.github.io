# Флешка мастера: скачивает установщики программ из programs.txt в папку MASTER\Soft,
# чтобы потом ставить их без интернета. Запускать на любом ПК с Windows 10/11 и интернетом.
# Программы берутся из официального каталога Microsoft winget (с сайтов самих разработчиков).

$ErrorActionPreference = 'Continue'
$root = $PSScriptRoot
$Host.UI.RawUI.WindowTitle = 'Tunevo: скачивание программ'

if (-not (Get-Command winget -ErrorAction SilentlyContinue)) {
    Write-Host 'На этом ПК нет winget. Обнови "Установщик приложений" (App Installer) в Microsoft Store и запусти снова.' -ForegroundColor Red
    exit 1
}

$soft = Join-Path $root 'Soft'
New-Item -ItemType Directory -Force -Path $soft | Out-Null
$list = Get-Content -Path (Join-Path $root 'programs.txt') -Encoding UTF8 |
        ForEach-Object { ($_ -split '#')[0].Trim() } | Where-Object { $_ }

$bad = @(); $skipped = 0; $fixed = @()
# Старые и битые установщики не удаляю: переношу в «_Старое_можно_удалить» в корне флешки.
function Park-Old([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return }
    $old = Join-Path (Split-Path $root -Parent) '_Старое_можно_удалить'
    New-Item -ItemType Directory -Force -Path $old | Out-Null
    $name = 'Soft_' + (Split-Path $path -Leaf); $dest = Join-Path $old $name; $n = 1
    while (Test-Path -LiteralPath $dest) { $dest = Join-Path $old ("{0}_{1}" -f $n, $name); $n++ }
    Move-Item -LiteralPath $path -Destination $dest -ErrorAction Stop
}
# Проверка: совпадает ли установщик с контрольной суммой из каталога winget
function Test-Installer([string]$dir) {
    $inst = Get-ChildItem -Path $dir -File -ErrorAction SilentlyContinue | Where-Object { $exts -contains $_.Extension } | Select-Object -First 1
    if (-not $inst) { return $false }
    $yaml = Get-ChildItem -Path $dir -Filter *.yaml -File -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($yaml) {
        $shas = @(Select-String -Path $yaml.FullName -Pattern 'InstallerSha256:\s*([0-9A-Fa-f]{64})' | ForEach-Object { $_.Matches[0].Groups[1].Value.ToUpper() })
        if ($shas.Count) { return ($shas -contains (Get-FileHash $inst.FullName -Algorithm SHA256).Hash) }
    }
    return ((Get-AuthenticodeSignature $inst.FullName).Status -ne 'HashMismatch' -and $inst.Length -gt 0)
}
$exts = '.exe', '.msi', '.msix', '.msixbundle', '.appx', '.appxbundle'
foreach ($id in $list) {
    Write-Host ''
    Write-Host "== $id" -ForegroundColor Cyan
    $dir = Join-Path $soft $id
    $verFile = Join-Path $dir 'version.txt'
    $have = @(Get-ChildItem -Path $dir -File -ErrorAction SilentlyContinue | Where-Object { $exts -contains $_.Extension })
    $show = (& winget show --id $id --exact --source winget --accept-source-agreements --disable-interactivity 2>$null) -join "`n"
    $latest = ''
    if ($show -match '(?m)^\s*(Version|Версия|Версія)\s*:\s*(\S+)') { $latest = $Matches[2] }
    $old = ''; if (Test-Path $verFile) { $old = (Get-Content $verFile -Raw).Trim() }
    if ($have.Count -and -not (Test-Installer $dir)) {
        Write-Host "   Установщик битый или недокачан ($($have[0].Name)). Качаю заново, старый пока не трогаю." -ForegroundColor Yellow
        $have = @(); $fixed += $id
    }
    if ($have.Count -and ((-not $latest) -or ($latest -eq $old))) {
        Write-Host "   Уже на флешке ($($have[0].Name)), качать заново не нужно." -ForegroundColor Green
        $skipped++; continue
    }
    if ($have.Count) { Write-Host "   Есть новая версия: $old → $latest" }
    $new = "$dir.new"
    if (Test-Path $new) { Remove-Item -Path $new -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $new | Out-Null
    $common = @('download', '--id', $id, '--exact', '--source', 'winget', '--download-directory', $new,
                '--accept-package-agreements', '--accept-source-agreements', '--disable-interactivity', '--skip-dependencies')
    & winget @common --scope machine
    if ($LASTEXITCODE -ne 0) { & winget @common }
    $got = @(Get-ChildItem -Path $new -File | Where-Object { $exts -contains $_.Extension })
    if ($got.Count -and -not (Test-Installer $new)) {
        Write-Host '   Скачанный файл не прошёл проверку, удаляю.' -ForegroundColor Yellow
        $got = @()
    }
    if ($got.Count) {
        if (Test-Path $dir) {
            try { Park-Old $dir } catch { Write-Host "   Старую папку убрать не смог, новая осталась в $new" -ForegroundColor Yellow; continue }
        }
        Rename-Item -Path $new -NewName (Split-Path $dir -Leaf)
        if ($latest) { Set-Content -Path $verFile -Value $latest -Encoding UTF8 }
        Write-Host "   OK: $($got[0].Name)" -ForegroundColor Green
    } else {
        Remove-Item -Path $new -Recurse -Force -ErrorAction SilentlyContinue
        if ($have.Count) { Write-Host '   Новая версия не скачалась, оставляю старую.' -ForegroundColor Yellow }
        else { Write-Host '   Не скачалось (поставится через интернет при установке)' -ForegroundColor Yellow; $bad += $id }
    }
}
if ($fixed) { Write-Host ''; Write-Host ('Заменены битые установщики: ' + ($fixed -join ', ')) -ForegroundColor Yellow }
if ($skipped) { Write-Host ''; Write-Host "Уже были на флешке и пропущены: $skipped" -ForegroundColor Green }

$size = (Get-ChildItem -Path $soft -Recurse -File | Measure-Object Length -Sum).Sum / 1MB
Write-Host ''
Write-Host ("Готово. В папке Soft {0:N0} МБ." -f $size) -ForegroundColor Green
if ($bad) { Write-Host ("Не скачались: " + ($bad -join ', ')) -ForegroundColor Yellow }
