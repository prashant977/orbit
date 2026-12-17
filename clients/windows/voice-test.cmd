@echo off
setlocal
set "ROOT=%~dp0..\.."
set "PYTHON=%ROOT%\.venv\Scripts\python.exe"
if not exist "%PYTHON%" (
  echo The source Python environment is missing: "%PYTHON%"
  echo Create it and install the voice extras before running this local test.
  pause
  exit /b 1
)
set "DOTNET_ROOT=%USERPROFILE%\.dotnet"
if exist "%DOTNET_ROOT%\dotnet.exe" (
  set "DOTNET=%DOTNET_ROOT%\dotnet.exe"
) else (
  set "DOTNET=dotnet"
)
"%DOTNET%" --version >nul 2>&1
if errorlevel 1 (
  echo Install the .NET 8 SDK to open the voice check window.
  pause
  exit /b 1
)
pushd "%ROOT%"
"%DOTNET%" run --project "%~dp0voice-ui\OrbitVoiceTest.csproj" -- --python "%PYTHON%" --stt whisper:small
set "RESULT=%ERRORLEVEL%"
popd
exit /b %RESULT%
