<#
.SYNOPSIS
  Start, extend, stop and reap headless Android emulators with a time lease.

.DESCRIPTION
  A headless emulator that is started detached outlives the shell that started it.
  If nothing stops it, it keeps using CPU for days. This script gives every
  emulator it starts a lease and a watchdog process. The watchdog stops the
  emulator when the lease ends, when the hard cap is reached, or when the
  lease file is removed.

  Commands:
    start  -Avd <name> [-Port 5556] [-Hours 2] [-MaxHours 8] [-ExtraArgs:'<emulator flags>'] [-NoWait]
    extend [-Port 5556] [-Hours 2]       add Hours to the lease (never past the cap)
    stop   [-Port 5556]                  stop the emulator and its watchdog
    status                               list leases and any headless emulator without one
    reap                                 stop every headless emulator that has no live lease

  Pass extra emulator flags as one string with the colon form, so PowerShell does not
  read them as its own parameters: -ExtraArgs:'-feature -WiFiPacketStream'

  start exits non-zero when the emulator dies before it boots.

  Windows PowerShell 5.1. Run it on the machine that hosts the emulator, for example:
    powershell -NoProfile -ExecutionPolicy Bypass -File emulator.ps1 start -Avd My_AVD

  Dot-sourcing the script with no command loads its functions only (used by emulator.tests.ps1).
#>
[CmdletBinding()]
param(
  [Parameter(Position = 0)]
  [ValidateSet('start', 'extend', 'stop', 'status', 'reap', 'watch')]
  [string]$Command,
  [string]$Avd,
  [int]$Port = 5556,
  [double]$Hours = 2,
  [double]$MaxHours = 8,
  [string]$ExtraArgs = '',
  [switch]$NoWait,
  [int]$BootTimeoutSec = 300
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$DefaultArgs = @('-no-window', '-no-audio', '-no-snapshot', '-gpu', 'swiftshader_indirect')
$StateDir = Join-Path $env:LOCALAPPDATA 'helix-emulator'
$WatchIntervalSec = 30

function Get-SdkRoot {
  foreach ($p in @($env:ANDROID_SDK_ROOT, $env:ANDROID_HOME, (Join-Path $env:LOCALAPPDATA 'Android\Sdk'))) {
    if ($p -and (Test-Path (Join-Path $p 'emulator\emulator.exe'))) { return $p }
  }
  throw 'Android SDK not found. Set ANDROID_SDK_ROOT.'
}

function Get-EmulatorExe { Join-Path (Get-SdkRoot) 'emulator\emulator.exe' }
function Get-AdbExe { Join-Path (Get-SdkRoot) 'platform-tools\adb.exe' }

# Runs adb and returns its stdout as one trimmed string. Windows PowerShell 5.1 turns native
# stderr into a terminating error under ErrorActionPreference Stop, and adb writes to stderr
# whenever the device is offline or booting, so stderr is dropped with a local Continue.
function Invoke-Adb([string[]]$AdbArgs) {
  $ErrorActionPreference = 'Continue'
  $adb = Get-AdbExe
  if (-not (Test-Path $adb)) { return '' }
  return ((& $adb @AdbArgs 2>$null) | Out-String).Trim()
}

function ConvertTo-Utc($v) {
  if ($v -is [DateTime]) { return $v.ToUniversalTime() }
  return [DateTime]::Parse([string]$v, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()
}

# New lease end for extend: Hours added to the later of now and the current end, never past the cap.
function Get-ExtendedExpiry([DateTime]$NowUtc, [DateTime]$ExpiresUtc, [DateTime]$CapUtc, [double]$AddHours) {
  if ($AddHours -le 0) { throw '-Hours must be above 0.' }
  $base = if ($ExpiresUtc -gt $NowUtc) { $ExpiresUtc } else { $NowUtc }
  $new = $base.AddHours($AddHours)
  if ($new -gt $CapUtc) { $new = $CapUtc }
  return $new
}

# A lease is live when its watchdog runs and neither its end nor its cap has passed.
function Test-LeaseLive($Lease, [DateTime]$NowUtc, [bool]$WatchdogAlive) {
  if (-not $Lease) { return $false }
  if (-not $WatchdogAlive) { return $false }
  if ($NowUtc -ge (ConvertTo-Utc $Lease.expiresUtc)) { return $false }
  if ($NowUtc -ge (ConvertTo-Utc $Lease.capUtc)) { return $false }
  return $true
}

function Get-PortFromCommandLine([string]$cmd) {
  if ($cmd -match '-port\s+(\d+)') { return [int]$Matches[1] }
  return 5554
}

function Get-LeasePath([int]$p) { Join-Path $StateDir "$p.json" }

function Read-Lease([int]$p) {
  $f = Get-LeasePath $p
  if (-not (Test-Path $f)) { return $null }
  try { return Get-Content $f -Raw | ConvertFrom-Json } catch { return $null }
}

function Write-Lease($lease) {
  if (-not (Test-Path $StateDir)) { New-Item -ItemType Directory -Path $StateDir | Out-Null }
  $tmp = (Get-LeasePath $lease.port) + '.tmp'
  $lease | ConvertTo-Json | Set-Content -Path $tmp -Encoding UTF8
  Move-Item -Path $tmp -Destination (Get-LeasePath $lease.port) -Force
}

function Remove-Lease([int]$p) { Remove-Item (Get-LeasePath $p) -Force -ErrorAction SilentlyContinue }

# Removes the lease only if it is still the one the caller read, so a stale watchdog
# never deletes the lease of a newer start on the same port.
function Remove-LeaseIfMatch([int]$p, $expected) {
  $current = Read-Lease $p
  if (-not $current) { return $false }
  if ([string]$current.startedUtc -ne [string]$expected.startedUtc) { return $false }
  if ([int]$current.emulatorPid -ne [int]$expected.emulatorPid) { return $false }
  Remove-Lease $p
  return $true
}

function Test-Pid([int]$procId) {
  if ($procId -le 0) { return $false }
  return [bool](Get-Process -Id $procId -ErrorAction SilentlyContinue)
}

# Starts a process that does not belong to this shell, so it survives an ssh session ending.
function Start-Detached([string]$commandLine) {
  $r = Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{ CommandLine = $commandLine }
  if ($r.ReturnValue -ne 0) { throw "Win32_Process.Create failed ($($r.ReturnValue)): $commandLine" }
  return [int]$r.ProcessId
}

function Get-HeadlessEmulators {
  Get-CimInstance Win32_Process | Where-Object {
    $_.Name -match '^(emulator|qemu-system-.*)\.exe$' -and $_.CommandLine -match '(^|\s)-no-window(\s|$)'
  }
}

function Stop-EmulatorOnPort([int]$p) {
  [void](Invoke-Adb @('-s', "emulator-$p", 'emu', 'kill'))
  $deadline = (Get-Date).AddSeconds(15)
  do {
    $left = @(Get-HeadlessEmulators | Where-Object { (Get-PortFromCommandLine $_.CommandLine) -eq $p })
    if ($left.Count -eq 0) { break }
    Start-Sleep -Seconds 1
  } while ((Get-Date) -lt $deadline)
  foreach ($proc in @(Get-HeadlessEmulators | Where-Object { (Get-PortFromCommandLine $_.CommandLine) -eq $p })) {
    Stop-Process -Id $proc.ProcessId -Force -ErrorAction SilentlyContinue
  }
}

function Stop-Leased([int]$p, [string]$reason) {
  $lease = Read-Lease $p
  Stop-EmulatorOnPort $p
  if ($lease -and $lease.watchdogPid -and ($lease.watchdogPid -ne $PID)) {
    Stop-Process -Id $lease.watchdogPid -Force -ErrorAction SilentlyContinue
  }
  if ($lease) { [void](Remove-LeaseIfMatch $p $lease) }
  Write-Output "stopped emulator-$p ($reason)"
}

# Returns 'booted', 'died' (the emulator process exited) or 'timeout'.
function Wait-Boot([int]$p, [int]$emulatorPid, [int]$timeoutSec) {
  $deadline = (Get-Date).AddSeconds($timeoutSec)
  while ((Get-Date) -lt $deadline) {
    if (-not (Test-Pid $emulatorPid)) { return 'died' }
    $v = Invoke-Adb @('-s', "emulator-$p", 'shell', 'getprop', 'sys.boot_completed')
    if ($v -eq '1') { return 'booted' }
    Start-Sleep -Seconds 3
  }
  if (-not (Test-Pid $emulatorPid)) { return 'died' }
  return 'timeout'
}

function Invoke-Start {
  if (-not $Avd) { throw 'start needs -Avd <name>.' }
  if ($Hours -le 0 -or $MaxHours -le 0) { throw '-Hours and -MaxHours must be above 0.' }
  $existing = Read-Lease $Port
  if ($existing -and (Test-Pid $existing.emulatorPid)) {
    throw "emulator-$Port is already running under a lease (AVD $($existing.avd)). Use extend or stop."
  }
  if (@(Get-HeadlessEmulators | Where-Object { (Get-PortFromCommandLine $_.CommandLine) -eq $Port }).Count -gt 0) {
    throw "A headless emulator without a lease is on port $Port. Run reap first."
  }

  $emuArgs = (@('-avd', $Avd, '-port', $Port) + $DefaultArgs) -join ' '
  if ($ExtraArgs) { $emuArgs += ' ' + $ExtraArgs }
  $now = [DateTime]::UtcNow
  $lease = [pscustomobject]@{
    avd         = $Avd
    port        = $Port
    emulatorPid = 0
    watchdogPid = 0
    startedUtc  = $now.ToString('o')
    expiresUtc  = $now.AddHours([math]::Min($Hours, $MaxHours)).ToString('o')
    capUtc      = $now.AddHours($MaxHours).ToString('o')
  }

  # Until the watchdog runs, nothing else would stop the emulator, so undo everything on any failure.
  $emuPid = 0
  $wdPid = 0
  try {
    $emuPid = Start-Detached ('"{0}" {1}' -f (Get-EmulatorExe), $emuArgs)
    $lease.emulatorPid = $emuPid
    Write-Lease $lease
    $wdPid = Start-Detached ('powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "{0}" watch -Port {1}' -f $PSCommandPath, $Port)
    $lease.watchdogPid = $wdPid
    Write-Lease $lease
  } catch {
    if ($wdPid) { Stop-Process -Id $wdPid -Force -ErrorAction SilentlyContinue }
    if ($emuPid) { Stop-EmulatorOnPort $Port }
    Remove-Lease $Port
    throw
  }

  Write-Output "started emulator-$Port (AVD $Avd), lease ends $($lease.expiresUtc), cap $($lease.capUtc)"
  if ($NoWait) { return }
  switch (Wait-Boot $Port $emuPid $BootTimeoutSec) {
    'booted' { Write-Output "emulator-$Port booted" }
    'died' {
      Stop-Process -Id $wdPid -Force -ErrorAction SilentlyContinue
      [void](Remove-LeaseIfMatch $Port $lease)
      throw "emulator-$Port exited before it booted (check the AVD name and that port $Port is free)."
    }
    'timeout' { Write-Output "emulator-$Port has not reported boot_completed after $BootTimeoutSec s; it is still running under its lease" }
  }
}

function Invoke-Extend {
  $lease = Read-Lease $Port
  if (-not $lease -or -not (Test-Pid $lease.emulatorPid)) { throw "No live lease on port $Port." }
  $new = Get-ExtendedExpiry ([DateTime]::UtcNow) (ConvertTo-Utc $lease.expiresUtc) (ConvertTo-Utc $lease.capUtc) $Hours
  $lease.expiresUtc = $new.ToString('o')
  Write-Lease $lease
  Write-Output "emulator-$Port lease ends $($lease.expiresUtc) (cap $($lease.capUtc))"
}

function Invoke-Status {
  $leased = @()
  if (Test-Path $StateDir) {
    foreach ($f in Get-ChildItem $StateDir -Filter '*.json') {
      $l = Read-Lease ([int]$f.BaseName)
      if (-not $l) { continue }
      $leased += [int]$l.port
      '{0}  AVD {1}  alive={2}  watchdog={3}  ends {4}  cap {5}' -f "emulator-$($l.port)", $l.avd, (Test-Pid $l.emulatorPid), (Test-Pid $l.watchdogPid), $l.expiresUtc, $l.capUtc
    }
  }
  foreach ($proc in @(Get-HeadlessEmulators | Where-Object { $_.Name -eq 'emulator.exe' })) {
    $p = Get-PortFromCommandLine $proc.CommandLine
    if ($leased -notcontains $p) { "emulator-$p  NO LEASE  pid $($proc.ProcessId)  started $($proc.CreationDate)" }
  }
}

function Invoke-Reap {
  $ports = @(Get-HeadlessEmulators | ForEach-Object { Get-PortFromCommandLine $_.CommandLine } | Sort-Object -Unique)
  foreach ($p in $ports) {
    $l = Read-Lease $p
    $wdAlive = [bool]($l -and (Test-Pid $l.watchdogPid))
    if (-not (Test-LeaseLive $l ([DateTime]::UtcNow) $wdAlive)) { Stop-Leased $p 'reap: no live lease' }
  }
}

function Invoke-Watch {
  while ($true) {
    $lease = Read-Lease $Port
    if (-not $lease) { Stop-EmulatorOnPort $Port; break }                  # lease removed: stop
    if ($lease.watchdogPid -and ($lease.watchdogPid -ne $PID)) { break }   # a newer start owns the port
    if (-not (Test-Pid $lease.emulatorPid)) { [void](Remove-LeaseIfMatch $Port $lease); break }
    $now = [DateTime]::UtcNow
    if ($now -ge (ConvertTo-Utc $lease.expiresUtc)) { Stop-Leased $Port 'lease ended'; break }
    if ($now -ge (ConvertTo-Utc $lease.capUtc)) { Stop-Leased $Port 'hard cap'; break }
    Start-Sleep -Seconds $WatchIntervalSec
  }
}

switch ($Command) {
  'start' { Invoke-Start }
  'extend' { Invoke-Extend }
  'stop' { Stop-Leased $Port 'stop command' }
  'status' { Invoke-Status }
  'reap' { Invoke-Reap }
  'watch' { Invoke-Watch }
  default {
    if ($MyInvocation.InvocationName -ne '.') { throw 'Give a command: start, extend, stop, status or reap.' }
  }
}
