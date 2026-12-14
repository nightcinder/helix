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
    extend [-Port 5556] [-Hours 2]       move the lease end to now + Hours (never past the cap)
    stop   [-Port 5556]                  stop the emulator and its watchdog
    status                               list leases and any headless emulator without one
    reap                                 stop every headless emulator that has no live lease

  Pass extra emulator flags as one string with the colon form, so PowerShell does not
  read them as its own parameters: -ExtraArgs:'-feature -WiFiPacketStream'

  Windows PowerShell 5.1. Run it on the machine that hosts the emulator, for example:
    powershell -NoProfile -ExecutionPolicy Bypass -File emulator.ps1 start -Avd My_AVD
#>
[CmdletBinding()]
param(
  [Parameter(Position = 0, Mandatory = $true)]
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

$Sdk = Get-SdkRoot
$EmulatorExe = Join-Path $Sdk 'emulator\emulator.exe'
$AdbExe = Join-Path $Sdk 'platform-tools\adb.exe'

function ConvertTo-Utc($v) {
  if ($v -is [DateTime]) { return $v.ToUniversalTime() }
  return [DateTime]::Parse([string]$v, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()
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

function Get-PortFromCommandLine([string]$cmd) {
  if ($cmd -match '-port\s+(\d+)') { return [int]$Matches[1] }
  return 5554
}

function Stop-EmulatorOnPort([int]$p) {
  $serial = "emulator-$p"
  if (Test-Path $AdbExe) { & $AdbExe -s $serial emu kill 2>$null | Out-Null }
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
  Remove-Lease $p
  Write-Output "stopped emulator-$p ($reason)"
}

function Wait-Boot([int]$p) {
  $serial = "emulator-$p"
  $deadline = (Get-Date).AddSeconds($BootTimeoutSec)
  while ((Get-Date) -lt $deadline) {
    $v = (& $AdbExe -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
    if ($v -eq '1') { return $true }
    Start-Sleep -Seconds 3
  }
  return $false
}

switch ($Command) {
  'start' {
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
    $emuPid = Start-Detached ('"{0}" {1}' -f $EmulatorExe, $emuArgs)
    $now = [DateTime]::UtcNow
    $lease = [pscustomobject]@{
      avd         = $Avd
      port        = $Port
      emulatorPid = $emuPid
      watchdogPid = 0
      startedUtc  = $now.ToString('o')
      expiresUtc  = $now.AddHours([math]::Min($Hours, $MaxHours)).ToString('o')
      capUtc      = $now.AddHours($MaxHours).ToString('o')
    }
    Write-Lease $lease
    $self = $PSCommandPath
    $wdPid = Start-Detached ('powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "{0}" watch -Port {1}' -f $self, $Port)
    $lease.watchdogPid = $wdPid
    Write-Lease $lease
    Write-Output "started emulator-$Port (AVD $Avd), lease ends $($lease.expiresUtc), cap $($lease.capUtc)"
    if (-not $NoWait) {
      if (Wait-Boot $Port) { Write-Output "emulator-$Port booted" }
      else { Write-Output "emulator-$Port did not report boot_completed within $BootTimeoutSec s (still leased)" }
    }
  }

  'extend' {
    $lease = Read-Lease $Port
    if (-not $lease -or -not (Test-Pid $lease.emulatorPid)) { throw "No live lease on port $Port." }
    $cap = (ConvertTo-Utc $lease.capUtc)
    $new = [DateTime]::UtcNow.AddHours($Hours)
    if ($new -gt $cap) { $new = $cap }
    $lease.expiresUtc = $new.ToString('o')
    Write-Lease $lease
    Write-Output "emulator-$Port lease ends $($lease.expiresUtc) (cap $($lease.capUtc))"
  }

  'stop' { Stop-Leased $Port 'stop command' }

  'status' {
    $leased = @()
    if (Test-Path $StateDir) {
      foreach ($f in Get-ChildItem $StateDir -Filter '*.json') {
        $l = Read-Lease ([int]$f.BaseName)
        if (-not $l) { continue }
        $leased += $l.port
        '{0}  AVD {1}  alive={2}  watchdog={3}  ends {4}  cap {5}' -f "emulator-$($l.port)", $l.avd, (Test-Pid $l.emulatorPid), (Test-Pid $l.watchdogPid), $l.expiresUtc, $l.capUtc
      }
    }
    foreach ($proc in @(Get-HeadlessEmulators | Where-Object { $_.Name -eq 'emulator.exe' })) {
      $p = Get-PortFromCommandLine $proc.CommandLine
      if ($leased -notcontains $p) { "emulator-$p  NO LEASE  pid $($proc.ProcessId)  started $($proc.CreationDate)" }
    }
  }

  'reap' {
    $ports = @(Get-HeadlessEmulators | ForEach-Object { Get-PortFromCommandLine $_.CommandLine } | Sort-Object -Unique)
    foreach ($p in $ports) {
      $l = Read-Lease $p
      $live = $l -and (Test-Pid $l.watchdogPid) -and ((ConvertTo-Utc $l.expiresUtc) -gt [DateTime]::UtcNow)
      if (-not $live) { Stop-Leased $p 'reap: no live lease' }
    }
  }

  'watch' {
    while ($true) {
      $lease = Read-Lease $Port
      if (-not $lease) { Stop-EmulatorOnPort $Port; break }
      if ($lease.watchdogPid -and ($lease.watchdogPid -ne $PID)) { break }  # replaced by a newer start
      if (-not (Test-Pid $lease.emulatorPid)) { Remove-Lease $Port; break }
      $now = [DateTime]::UtcNow
      if ($now -ge (ConvertTo-Utc $lease.expiresUtc)) { Stop-Leased $Port 'lease ended'; break }
      if ($now -ge (ConvertTo-Utc $lease.capUtc)) { Stop-Leased $Port 'hard cap'; break }
      Start-Sleep -Seconds $WatchIntervalSec
    }
  }
}
