# Tests for emulator.ps1. Plain asserts, no Pester, so it runs on a stock Windows PowerShell 5.1:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.tests.ps1
# It starts no emulator: process and CIM calls are replaced with stubs.

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'emulator.ps1')

$StateDir = Join-Path ([IO.Path]::GetTempPath()) ("helix-emulator-test-" + [guid]::NewGuid())
$script:failures = 0
$script:passes = 0

function Assert([bool]$cond, [string]$name) {
  if ($cond) { $script:passes++ } else { $script:failures++; Write-Output "FAIL: $name" }
}

function Assert-Throws([scriptblock]$block, [string]$name) {
  $threw = $false
  try { & $block } catch { $threw = $true }
  Assert $threw $name
}

$t = [DateTime]::new(2026, 1, 1, 12, 0, 0, [DateTimeKind]::Utc)

# ConvertTo-Utc
Assert ((ConvertTo-Utc $t.ToString('o')) -eq $t) 'ConvertTo-Utc parses a round-trip string'
Assert ((ConvertTo-Utc $t) -eq $t) 'ConvertTo-Utc accepts a DateTime'

# Get-PortFromCommandLine
Assert ((Get-PortFromCommandLine 'emulator.exe -avd X -port 5558 -no-window') -eq 5558) 'port read from -port'
Assert ((Get-PortFromCommandLine 'emulator.exe -avd X -no-window') -eq 5554) 'port defaults to 5554'

# Get-ExtendedExpiry
$cap = $t.AddHours(8)
Assert ((Get-ExtendedExpiry $t $t.AddHours(2) $cap 1) -eq $t.AddHours(3)) 'extend adds to the current end, never shortens'
Assert ((Get-ExtendedExpiry $t $t.AddHours(-1) $cap 1) -eq $t.AddHours(1)) 'extend after the end counts from now'
Assert ((Get-ExtendedExpiry $t $t.AddHours(2) $cap 10) -eq $cap) 'extend stops at the cap'
Assert-Throws { Get-ExtendedExpiry $t $t $cap 0 } 'extend rejects 0 hours'
Assert-Throws { Get-ExtendedExpiry $t $t $cap -1 } 'extend rejects negative hours'

# Test-LeaseLive
$lease = [pscustomobject]@{ expiresUtc = $t.AddHours(1).ToString('o'); capUtc = $t.AddHours(8).ToString('o') }
Assert (Test-LeaseLive $lease $t $true) 'lease live before its end with a watchdog'
Assert (-not (Test-LeaseLive $lease $t $false)) 'lease not live without a watchdog'
Assert (-not (Test-LeaseLive $lease $t.AddHours(1) $true)) 'lease not live at its end'
$capped = [pscustomobject]@{ expiresUtc = $t.AddHours(9).ToString('o'); capUtc = $t.AddHours(8).ToString('o') }
Assert (-not (Test-LeaseLive $capped $t.AddHours(8) $true)) 'lease not live at the cap'
Assert (-not (Test-LeaseLive $null $t $true)) 'no lease is not live'

# Remove-LeaseIfMatch: a stale watchdog must not delete a newer lease
$a = [pscustomobject]@{ avd = 'X'; port = 5590; emulatorPid = 111; watchdogPid = 0; startedUtc = $t.ToString('o'); expiresUtc = $t.AddHours(1).ToString('o'); capUtc = $t.AddHours(8).ToString('o') }
$b = [pscustomobject]@{ avd = 'X'; port = 5590; emulatorPid = 222; watchdogPid = 0; startedUtc = $t.AddMinutes(5).ToString('o'); expiresUtc = $t.AddHours(1).ToString('o'); capUtc = $t.AddHours(8).ToString('o') }
Write-Lease $b
Assert (-not (Remove-LeaseIfMatch 5590 $a)) 'stale lease does not match the newer one'
Assert (Test-Path (Get-LeasePath 5590)) 'newer lease kept'
Assert (Remove-LeaseIfMatch 5590 $b) 'matching lease removed'
Assert (-not (Test-Path (Get-LeasePath 5590))) 'lease file gone'

# Invoke-Adb: stderr from a native command must not throw under ErrorActionPreference Stop
function Get-AdbExe { (Get-Command cmd.exe).Source }
$adbOut = Invoke-Adb @('/c', 'echo out & echo err 1>&2 & exit 1')
Assert ($adbOut -eq 'out') 'Invoke-Adb returns stdout and drops stderr without throwing'

# Invoke-Start: stubs for every process and CIM call
function Get-HeadlessEmulators { @() }
function Get-EmulatorExe { 'emulator.exe' }
function Stop-EmulatorOnPort([int]$p) { $script:stoppedPort = $p }
$Avd = 'Test_AVD'; $Port = 5599; $Hours = 1; $MaxHours = 2; $ExtraArgs = ''

# The watchdog fails to start: the emulator is stopped and no lease is left
$script:calls = 0; $script:stoppedPort = 0
function Start-Detached([string]$c) { $script:calls++; if ($script:calls -eq 1) { return 4242 }; throw 'watchdog launch failed' }
$NoWait = $true
Assert-Throws { Invoke-Start } 'start throws when the watchdog cannot start'
Assert ($script:stoppedPort -eq 5599) 'start stops the emulator when the watchdog cannot start'
Assert (-not (Test-Path (Get-LeasePath 5599))) 'start leaves no lease when the watchdog cannot start'

# The emulator dies before it boots: start fails and removes its lease
$script:calls = 0
function Start-Detached([string]$c) { $script:calls++; return 990000 + $script:calls }
function Wait-Boot([int]$p, [int]$emulatorPid, [int]$timeoutSec) { 'died' }
$NoWait = $false
Assert-Throws { Invoke-Start } 'start throws when the emulator dies before boot'
Assert (-not (Test-Path (Get-LeasePath 5599))) 'start removes the lease when the emulator dies before boot'

# The emulator boots: the lease holds both process ids
$script:calls = 0
function Wait-Boot([int]$p, [int]$emulatorPid, [int]$timeoutSec) { 'booted' }
$out = Invoke-Start | Out-String
$l = Read-Lease 5599
Assert ($out -match 'booted') 'start reports boot'
Assert ($l -and $l.emulatorPid -eq 990001 -and $l.watchdogPid -eq 990002) 'lease holds emulator and watchdog ids'

Remove-Item $StateDir -Recurse -Force -ErrorAction SilentlyContinue
Write-Output "$($script:passes) passed, $($script:failures) failed"
if ($script:failures -gt 0) { exit 1 }
