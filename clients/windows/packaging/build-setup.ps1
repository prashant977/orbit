<#
.SYNOPSIS
  Build OrbitSetup-<version>.exe: the desktop app with everything it needs.

.DESCRIPTION
  1. The app, with its own copy of .NET.
  2. The python.org embeddable Python (pinned, signatures checked), with
     Orbit's engine and the packages listed in setup-requirements.txt.
  3. The speech model (Whisper) and the natural voice (Kokoro), from
     ~\.orbit\models on this PC, or downloaded with -Download.
  4. OpenAI's Codex program (Apache-2.0), for the ChatGPT sign-in.
  5. Inno Setup (pinned) packs it all into out\.

  Claude Code is not in the file: its licence does not allow that. The setup
  downloads it from Anthropic while it installs (Orbit.iss).

  Nothing is signed or published.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File clients\windows\packaging\build-setup.ps1
#>
param(
  [string] $HostPython = "",
  [switch] $Download,
  [switch] $StageOnly
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Here = $PSScriptRoot
$Root = (Resolve-Path -LiteralPath (Join-Path $Here "..\..\..")).Path
$Out = Join-Path $Here "out"
$Stage = Join-Path $Out "setup"
$Cache = Join-Path $Out "downloads"
if (-not $HostPython) { $HostPython = Join-Path $Root ".venv\Scripts\python.exe" }
$Dotnet = Join-Path $HOME ".dotnet\dotnet.exe"
if (Test-Path -LiteralPath $Dotnet) { $env:DOTNET_ROOT = Split-Path $Dotnet } else { $Dotnet = "dotnet" }
$env:DOTNET_CLI_TELEMETRY_OPTOUT = "1"

# To move to a newer version, change the address and the hash together.
$Pins = @{
  "python.zip" = @("https://www.python.org/ftp/python/3.12.10/python-3.12.10-embed-amd64.zip", "4acbed6dd1c744b0376e3b1cf57ce906f9dc9e95e68824584c8099a63025a3c3")
  "codex.tgz"  = @("https://registry.npmjs.org/@openai/codex/-/codex-0.178.0-win32-x64.tgz", "f46df8a75169eb560dc97aad9d1d70dd25a485a92327d876e22920607ea4f440")
  "codex-LICENSE.txt" = @("https://raw.githubusercontent.com/openai/codex/rust-v0.178.0/LICENSE", "d17f227e4df5da1600391338865ce0f3055211760a36688f816941d58232d8dc")
  "codex-NOTICE.txt" = @("https://raw.githubusercontent.com/openai/codex/rust-v0.178.0/NOTICE", "9d71575ecfd9a843fc1677b0efb08053c6ba9fd686a0de1a6f5382fd3c220915")
  "inno.zip"   = @("https://www.nuget.org/api/v2/package/Tools.InnoSetup/7.1.1", "116cc1548c861f2f9bb9aef9b3017ed834e49804b6435853a8b6ba2e8f76ba67")
}

function Get-Pinned([string] $Name) {
  $Path = Join-Path $Cache $Name
  if (-not (Test-Path -LiteralPath $Path)) {
    Invoke-WebRequest -Uri $Pins[$Name][0] -OutFile $Path -UseBasicParsing
  }
  $Hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $Path).Hash
  if ($Hash -ne $Pins[$Name][1]) { throw "$Name has SHA-256 $Hash, expected $($Pins[$Name][1])" }
  return $Path
}

function Assert-Signer([string] $Path, [string] $Name) {
  $Sig = Get-AuthenticodeSignature -LiteralPath $Path
  if ($Sig.Status -ne "Valid" -or $Sig.SignerCertificate.Subject -notlike "*$Name*") {
    throw "$Path is not signed by $Name ($($Sig.Status))"
  }
}

function Assert-Ok([string] $What) {
  if ($LASTEXITCODE -ne 0) { throw "$What failed" }
}

if (Test-Path -LiteralPath $Stage) { Remove-Item -LiteralPath $Stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Stage, $Cache, "$Stage\licenses", "$Stage\tools\codex", "$Stage\models" | Out-Null

Write-Host "1/5 the app"
& $Dotnet publish (Join-Path $Root "clients\windows\app\Orbit.csproj") -c Release -r win-x64 --self-contained true -nologo -v q `
  -p:PublishReadyToRun=true -p:DebugType=None -p:DebugSymbols=false "-p:PathMap=$Root=orbit" -o $Stage
Assert-Ok "the app's build"
$Version = (Select-String -LiteralPath (Join-Path $Root "pyproject.toml") -Pattern '^version = "(.+)"').Matches[0].Groups[1].Value

Write-Host "2/5 the engine"
$PyDir = Join-Path $Stage "brain\python"
Expand-Archive -LiteralPath (Get-Pinned "python.zip") -DestinationPath $PyDir
$Python = Join-Path $PyDir "python.exe"
Assert-Signer $Python "Python Software Foundation"
# This file is the whole search path of an embeddable Python.
$Pth = Get-ChildItem -LiteralPath $PyDir -Filter "python*._pth"
Set-Content -LiteralPath $Pth.FullName -Encoding ascii -Value @(($Pth.BaseName + ".zip"), ".", "Lib\site-packages", "import site")
$Site = Join-Path $PyDir "Lib\site-packages"
$Pip = @("-I", "-m", "pip", "install", "--isolated", "--disable-pip-version-check", "--no-compile", "--no-deps", "-q", "--target", $Site)
$Minor = & $HostPython -c "import sys; print('%d.%d' % sys.version_info[:2])"
if ($Minor -ne "3.12") { throw "the host Python is $Minor; it must be 3.12, like the one in the setup" }
& $HostPython @Pip --only-binary ":all:" -r (Join-Path $Here "setup-requirements.txt")
Assert-Ok "installing the packages"
& $HostPython @Pip $Root
Assert-Ok "installing the engine"
Get-ChildItem -LiteralPath $Site -Recurse -Filter "direct_url.json" | Remove-Item -Force
if (Test-Path -LiteralPath "$Site\bin") { Remove-Item -LiteralPath "$Site\bin" -Recurse -Force }
# ONNX Runtime needs the Visual C++ runtime, which a fresh PC does not have.
foreach ($Dll in "msvcp140.dll", "msvcp140_1.dll", "vcruntime140.dll", "vcruntime140_1.dll") {
  $From = Join-Path $env:SystemRoot "System32\$Dll"
  Assert-Signer $From "Microsoft"
  Copy-Item -LiteralPath $From -Destination $PyDir -Force
}
& $Python -I -B -m compileall -f -q -j 0 --invalidation-mode unchecked-hash -s $PyDir -p "brain\python" (Join-Path $PyDir "Lib")
Assert-Ok "compiling the engine"
& $Python -I -B -c "import orbit.desktop, orbit.claude_code, orbit.codex_agent, orbit.key_agent, orbit.audio.tts, sounddevice, onnx_asr, kokoro_onnx, onnxruntime"
Assert-Ok "the engine's import check"

Write-Host "3/5 speech and voice"
if ($Download) {
  $env:ORBIT_MODELS_DIR = Join-Path $Stage "models"
  & $Python -I -B -c "from orbit.audio.local_speech import install; install('whisper:small')"
  Assert-Ok "downloading the speech model"
  & $Python -I -B -m orbit.audio.tts
  Assert-Ok "downloading the voice"
  Remove-Item env:ORBIT_MODELS_DIR
} else {
  foreach ($Model in "whisper-small-quantized", "kokoro") {
    Copy-Item -LiteralPath (Join-Path $HOME ".orbit\models\$Model") -Destination (Join-Path $Stage "models") -Recurse
  }
}

Write-Host "4/5 Codex"
$Codex = Join-Path $Out "codex"
if (Test-Path -LiteralPath $Codex) { Remove-Item -LiteralPath $Codex -Recurse -Force }
New-Item -ItemType Directory -Path $Codex | Out-Null
& "$env:SystemRoot\System32\tar.exe" -xf (Get-Pinned "codex.tgz") -C $Codex "package/vendor/x86_64-pc-windows-msvc/bin/codex.exe"
Assert-Ok "unpacking Codex"
Move-Item -LiteralPath "$Codex\package\vendor\x86_64-pc-windows-msvc\bin\codex.exe" -Destination "$Stage\tools\codex\codex.exe"
Remove-Item -LiteralPath $Codex -Recurse -Force
Assert-Signer "$Stage\tools\codex\codex.exe" "OpenAI"
Copy-Item -LiteralPath (Get-Pinned "codex-LICENSE.txt") -Destination "$Stage\licenses"
Copy-Item -LiteralPath (Get-Pinned "codex-NOTICE.txt") -Destination "$Stage\licenses"
Copy-Item -LiteralPath (Join-Path $Root "LICENSE") -Destination "$Stage\licenses\Orbit-LICENSE.txt"
Copy-Item -LiteralPath (Join-Path $Here "third-party.txt") -Destination "$Stage\licenses"

if ($StageOnly) { Write-Host "staged in $Stage"; return }

Write-Host "5/5 the setup"
$Inno = Join-Path $Out "inno"
if (-not (Test-Path -LiteralPath "$Inno\tools\ISCC.exe")) {
  Expand-Archive -LiteralPath (Get-Pinned "inno.zip") -DestinationPath $Inno -Force
}
Assert-Signer "$Inno\tools\ISCC.exe" "Pyrsys"
& "$Inno\tools\ISCC.exe" /Q "/DVersion=$Version" "/DStage=$Stage" "/O$Out" (Join-Path $Here "Orbit.iss")
Assert-Ok "Inno Setup"
$Setup = Get-Item -LiteralPath (Join-Path $Out "OrbitSetup-$Version.exe")
Write-Host "built $($Setup.FullName) ($([math]::Round($Setup.Length / 1MB)) MB)"
Write-Host "sha256 $((Get-FileHash -Algorithm SHA256 -LiteralPath $Setup.FullName).Hash)"
