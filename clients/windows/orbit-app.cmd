@echo off
rem Builds (a few seconds) and starts the Orbit app from this checkout.
setlocal
set "ROOT=%~dp0..\.."
if not exist "%ROOT%\.venv\Scripts\python.exe" (
  echo Orbit's Python environment is missing. In "%ROOT%" run:
  echo   py -m venv .venv
  echo   .venv\Scripts\python -m pip install -e ".[voice,local-stt,natural-voice]"
  echo   .venv\Scripts\orbit speech-model install whisper:small
  echo   .venv\Scripts\orbit speech-model install parakeet:v3
  echo   .venv\Scripts\python -m orbit.audio.tts
  pause
  exit /b 1
)
set "DOTNET=dotnet"
if exist "%USERPROFILE%\.dotnet\dotnet.exe" (
  set "DOTNET_ROOT=%USERPROFILE%\.dotnet"
  set "DOTNET=%USERPROFILE%\.dotnet\dotnet.exe"
)
set "APP=%~dp0app\bin\Release\net8.0-windows\Orbit.exe"
"%DOTNET%" build "%~dp0app\Orbit.csproj" -c Release -nologo -v q
if errorlevel 1 (
  echo.
  echo Orbit was not built. If it is already running, use its icon near the clock
  echo ^(Quit Orbit to load a new version^). Otherwise install the .NET 8 SDK.
  pause
  exit /b 1
)
start "" "%APP%"
