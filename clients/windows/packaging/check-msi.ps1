<#
.SYNOPSIS
  Install the built Orbit MSI, check what a user sees, then remove it.

.DESCRIPTION
  For a throwaway Windows account (the msi CI job), run as that user. It
  installs the MSI silently and checks:
  - Apps and features lists Orbit (an uninstall entry named Orbit, with
    its version and the uninstall command);
  - the Start menu entries "Orbit" and "Orbit Voice Check" point at their
    installed launchers;
  - the installed files are there, and the installed brain imports, with the
    parts of pywin32 that mcp uses;
  - bin\ is on the user's PATH, and orbit-brain.cmd and orbit-windows.exe
    found by name there are the installed ones;
  - removing it takes away the entry, the Start menu entries, the folder and the
    PATH entry.
  Both msiexec logs are written next to the MSI.

.EXAMPLE
  pwsh clients/windows/packaging/check-msi.ps1 -Msi clients/windows/packaging/out/Orbit-0.2.0-x64.msi
#>
param(
  [Parameter(Mandatory = $true)] [string] $Msi,
  # Default: the version in the file name build-msi.ps1 gives it.
  [string] $Version = ""
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$Msi = (Resolve-Path -LiteralPath $Msi).Path
if (-not $Version) {
  if ((Split-Path -Leaf $Msi) -notmatch '^Orbit-(\d+\.\d+\.\d+)-x64\.msi$') { throw "pass -Version: no version in the file name $Msi" }
  $Version = $Matches[1]
}
$Logs = Split-Path -Parent $Msi
$InstallDir = Join-Path $env:LOCALAPPDATA "Programs\Orbit"
$Shortcut = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs\Orbit.lnk"
$VoiceShortcut = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs\Orbit Voice Check.lnk"
# Windows Installer may publish the Apps and features entry under HKLM even
# for this per-user package; its files, shortcut, and PATH remain user-scoped.
$UninstallKeys = @(
  "HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*"
  "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*"
)

function Get-AppsEntry {
  @(Get-ItemProperty -Path $UninstallKeys -ErrorAction SilentlyContinue |
    Where-Object { $_.PSObject.Properties["DisplayName"] -and $_.DisplayName -ceq "Orbit" })
}

function Invoke-Msiexec([string[]] $Arguments) {
  $p = Start-Process -FilePath "msiexec.exe" -ArgumentList $Arguments -Wait -PassThru
  # 3010: done, a restart is needed to finish; 1641: done, a restart was started.
  if ($p.ExitCode -notin @(0, 3010, 1641)) { throw "msiexec $($Arguments -join ' ') exited with $($p.ExitCode)" }
}

if (Get-AppsEntry) { throw "Orbit is already installed on this machine; this check needs a clean one" }

Write-Host "install"
Invoke-Msiexec @("/i", "`"$Msi`"", "/qn", "/norestart", "/l*v", "`"$(Join-Path $Logs 'install.log')`"")

$Entry = @(Get-AppsEntry)
if ($Entry.Count -ne 1) { throw "Apps and features: expected one Orbit entry, found $($Entry.Count)" }
$Entry = $Entry[0]
if ($Entry.DisplayVersion -ne $Version) { throw "Apps and features: version $($Entry.DisplayVersion), expected $Version" }
if ($Entry.Publisher -ne "Orbit") { throw "Apps and features: publisher '$($Entry.Publisher)'" }
if (-not ($Entry.UninstallString -match "MsiExec\.exe")) { throw "Apps and features: no uninstall command ($($Entry.UninstallString))" }
Write-Host "Apps and features: $($Entry.DisplayName) $($Entry.DisplayVersion)"

foreach ($f in @("orbit.cmd", "orbit-brain.cmd", "bin\orbit-brain.cmd", "bin\orbit-windows.exe", "bin\OrbitVoiceTest.exe", "brain\python\python.exe", "LICENSE.txt")) {
  if (-not (Test-Path -LiteralPath (Join-Path $InstallDir $f))) { throw "missing after install: $f" }
}

# What a user types in a new CMD window finds both commands on PATH (public
# #1105: orbit-brain.cmd was only in the install folder, not on PATH). A new
# terminal reads PATH from the registry; this process still has the old one.
# The installer adds bin\ to the user's PATH (System="no"), and the
# uninstall takes it away again (public #1131).
function Get-UserPathEntries {
  @(([Environment]::GetEnvironmentVariable("Path", "User") + "") -split ";" |
    Where-Object { $_ } | ForEach-Object { $_.TrimEnd("\") })
}
$BinDir = Join-Path $InstallDir "bin"
if ((Get-UserPathEntries) -notcontains $BinDir) { throw "user PATH is missing $BinDir" }
# cmd.exe and where.exe look in the current folder before PATH: run from one
# with no launcher in it, so only the installed copy can answer (public #1131).
Push-Location -LiteralPath $env:TEMP
$OldPath = $env:Path
$env:Path = [Environment]::GetEnvironmentVariable("Path", "Machine") + ";" + [Environment]::GetEnvironmentVariable("Path", "User")
try {
  foreach ($Name in @("orbit-brain.cmd", "orbit-windows.exe")) {
    $Found = @(& where.exe $Name 2>$null)
    if ($LASTEXITCODE -ne 0 -or -not $Found) { throw "$Name is not on PATH after install" }
    $Want = Join-Path $BinDir $Name
    if ($Found[0].Trim() -ne $Want) { throw "$Name resolves to '$($Found[0])', expected '$Want'" }
    Write-Host "on PATH: $Name -> $($Found[0])"
  }
  # By name, through the bin\ launcher, to the brain: it answers --help.
  $Help = & cmd.exe /d /c "orbit-brain.cmd --help" | Out-String
  if ($LASTEXITCODE -ne 0 -or $Help -notmatch "usage") { throw "orbit-brain.cmd --help by name failed: $Help" }
  Write-Host "orbit-brain.cmd by name: starts the brain"
} finally {
  $env:Path = $OldPath
  Pop-Location
}
# The launchers keep CRLF line ends (cmd can miss a goto label in LF-only files).
$Launcher = [IO.File]::ReadAllText((Join-Path $InstallDir "orbit.cmd"))
if ($Launcher -match "[^\r]`n") { throw "orbit.cmd was installed with LF-only line ends" }
if ($Launcher -notmatch '(?i)if /i "!TASK!"=="/voice"') { throw "orbit.cmd is missing its safe /voice command" }
if ($Launcher -notmatch '(?i)orbit\.cli run --voice') { throw "orbit.cmd does not launch voice requests" }

if (-not (Test-Path -LiteralPath $Shortcut)) { throw "no Start menu entry at $Shortcut" }
$Link = (New-Object -ComObject WScript.Shell).CreateShortcut($Shortcut)
$Want = Join-Path $InstallDir "orbit.cmd"
if ($Link.TargetPath -ne $Want) { throw "the Start menu entry points at '$($Link.TargetPath)', expected '$Want'" }
Write-Host "Start menu: Orbit -> $($Link.TargetPath)"

if (-not (Test-Path -LiteralPath $VoiceShortcut)) { throw "no Start menu entry at $VoiceShortcut" }
$VoiceLink = (New-Object -ComObject WScript.Shell).CreateShortcut($VoiceShortcut)
$VoiceWant = Join-Path $BinDir "OrbitVoiceTest.exe"
if ($VoiceLink.TargetPath -ne $VoiceWant) {
  throw "the voice check entry points at '$($VoiceLink.TargetPath)', expected '$VoiceWant'"
}
Write-Host "Start menu: Orbit Voice Check -> $($VoiceLink.TargetPath)"

$Python = Join-Path $InstallDir "brain\python\python.exe"
& $Python -I -B -c "import orbit.cli, sounddevice, pywintypes, win32api, win32con, win32job, mcp.os.win32.utilities; print('installed brain and microphone imports')"
if ($LASTEXITCODE -ne 0) { throw "the installed brain or microphone input does not import" }

Write-Host "uninstall"
Invoke-Msiexec @("/x", "`"$Msi`"", "/qn", "/norestart", "/l*v", "`"$(Join-Path $Logs 'uninstall.log')`"")
if (Get-AppsEntry) { throw "Apps and features still lists Orbit after uninstall" }
if (Test-Path -LiteralPath $Shortcut) { throw "the Start menu entry is still there after uninstall" }
if (Test-Path -LiteralPath $VoiceShortcut) { throw "the voice check entry is still there after uninstall" }
if (Test-Path -LiteralPath $InstallDir) { throw "$InstallDir is still there after uninstall" }
if ((Get-UserPathEntries) -contains $BinDir) { throw "user PATH still has $BinDir after uninstall" }
Write-Host "install check: PASS"
