# Флешка мастера: режим окна. Подключается, когда программу открыла Fleshka-Mastera.exe (MK_GUI=1).
# Вся проверенная логика остаётся прежней — меняется только то, как текст и вопросы
# показываются: вместо консоли они уходят в окно программы, ответы приходят из окна.
$ProgressPreference = 'SilentlyContinue'
$ConfirmPreference = 'None'
if (-not $script:mkOut) {
    $script:mkOut = New-Object IO.StreamWriter([Console]::OpenStandardOutput(), (New-Object Text.UTF8Encoding($false)))
    $script:mkOut.AutoFlush = $true
    $script:mkIn = New-Object IO.StreamReader([Console]::OpenStandardInput(), (New-Object Text.UTF8Encoding($false)))
}
function MkEsc([string]$t) { return ("$t" -replace "`r`n", "`n" -replace "`r", '' -replace "`n", [string][char]0x1E -replace "`t", '    ') }
function MkSend([string]$kind, [string[]]$parts) {
    $line = '@@' + $kind
    foreach ($p in $parts) { $line += "`t" + (MkEsc $p) }
    try { $script:mkOut.WriteLine($line) } catch { [Environment]::Exit(0) }
}
function MkRead([switch]$Soft) {
    $a = $null
    try { $a = $script:mkIn.ReadLine() } catch {}
    if ($null -eq $a) {
        # окно закрыли: программа как раз ждала ответа, значит ничего не делала — тихо выходим.
        # Мягкий вариант (проверка экрана) сначала отвечает «нет», чтобы вернуть как было.
        if ($Soft -and -not $script:mkEof) { $script:mkEof = $true; return 'н' }
        [Environment]::Exit(0)
    }
    return "$a".Trim()
}
function Clear-Host { MkSend 'CLEAR' @() }
function Write-Host {
    param([Parameter(Position = 0, ValueFromPipeline = $true)]$Object, [switch]$NoNewline, $Separator = ' ', $ForegroundColor = '', $BackgroundColor = '',
          [Parameter(ValueFromRemainingArguments = $true)]$Rest)
    process {
        if ($Object -is [array]) { $s = (@($Object) | ForEach-Object { "$_" }) -join "$Separator" } else { $s = "$Object" }
        foreach ($r in @($Rest)) { if ($null -ne $r) { $s += "$Separator$r" } }
        if ($s.StartsWith("`r")) { MkSend 'CR' @(); $s = $s.TrimStart("`r") }
        $nn = '0'; if ($NoNewline) { $nn = '1' }
        MkSend 'TEXT' @("$ForegroundColor", "$BackgroundColor", $nn, $s)
    }
}
function Read-Host {
    param([Parameter(Position = 0)]$Prompt = '', [switch]$AsSecureString)
    $p = "$Prompt".Trim()
    if ($p -match '\(д/н') {
        MkSend 'ASK' @(($p -replace '\s*\(д/н[^)]*\)\s*', ' ').Trim())
    } elseif ($p -match 'Enter') {
        $lbl = 'Дальше'; $txt = ''
        if ($p -match '(?i)^(нажми|жми)\s+Enter\s*,?\s*(чтобы)?\s*(.+)$') { $lbl = $Matches[3] }
        elseif ($p -match '^Enter\s*[—-]\s*(.+)$') { $lbl = $Matches[1] }
        elseif ($p -match '(?i)^(.+?)[,.]?\s*(нажми|жми)\s+Enter\s*[.!]?$') { $txt = $Matches[1]; $lbl = 'Готово' }
        elseif ($p -notmatch '(?i)^(нажми|жми)?\s*Enter\s*$') { $txt = $p }
        $lbl = $lbl.Trim(); if ($lbl.Length -gt 28) { $txt = $lbl; $lbl = 'Дальше' }
        MkSend 'PAUSE' @(($lbl.Substring(0, 1).ToUpper() + $lbl.Substring(1)), $txt)
    } else { MkSend 'INPUT' @($p) }
    return (MkRead)
}
function Wrap([string]$t, [int]$ind) { return ,@("$t") }
function UiWidth { return 80 }
function UiW { return 80 }
function Set-Look {}
function Set-Font {}
function Set-Palette {}
function Banner([string]$sub = '') { $pc = ''; if (Get-Command PcLine -CommandType Function -ErrorAction SilentlyContinue) { try { $pc = PcLine } catch {} }; MkSend 'CLEAR' @(); MkSend 'BANNER' @($sub, $pc) }
function Head([string]$t) { MkSend 'CLEAR' @(); MkSend 'BANNER' @($t, '') }
function Section([string]$t) { MkSend 'SECTION' @($t) }
function Progress([int]$v, [int]$max, [string]$t) { MkSend 'PROGRESS' @("$v", "$max", $t) }
function Item([string]$k, [string]$t, [string]$c = 'White', [string]$hint = '') { MkSend 'ITEM' @($k, $t, $c, $hint) }
function Checklist([string]$q) { MkSend 'CHECKLIST' @($q); return (MkRead) }
function Choose([string]$q = 'Выбери цифру') { MkSend 'CHOOSE' @($q); return (MkRead) }
function Say([string]$t)  { MkSend 'SAY' @($t) }
function Info([string]$t) { MkSend 'INFO' @($t.Trim()) }
function Good([string]$t) { MkSend 'GOOD' @($t) }
function Bad([string]$t)  { MkSend 'BAD' @($t) }
function Big([string]$t, [string]$bg) { MkSend 'BIG' @($t, $bg) }
function Ask([string]$q)  { MkSend 'ASK' @($q.Trim()); return ((MkRead) -match '^(д|Д|l|L|y|Y)') }
function Ask3([string]$q) { MkSend 'ASK3' @($q.Trim()); $a = MkRead; if ($a -eq '1') { return 'yes' }; if ($a -eq '2') { return 'no' }; return 'unk' }
function Ask-Timed([string]$q, [int]$sec) { MkSend 'ASKT' @($q.Trim(), "$sec"); return ((MkRead -Soft) -match '^(д|Д)') }
function Pause-Key {
    $lbl = 'Готово'
    MkSend 'PAUSE' @($lbl); MkRead | Out-Null
}
function Stick-Status([string]$state, [string]$text) { MkSend 'STICK' @($state, $text) }
# Другие части набора (экран, облегчение, докачка) запускаются в том же окне, а не в новой консоли
function powershell.exe {
    $q = foreach ($a in $args) { $s = "$a"; if ($s -match '[\s"]' -or $s -eq '') { '"' + ($s -replace '"', '\"') + '"' } else { $s } }
    $p = Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -ArgumentList ($q -join ' ') -NoNewWindow -Wait -PassThru
    $global:LASTEXITCODE = $p.ExitCode
}
