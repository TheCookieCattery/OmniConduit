@echo off
setlocal
cd /d "%~dp0"

set "PAGE=Omniconduit_desktop.html"
if not exist "%PAGE%" (
  echo Cannot find %PAGE% in:
  echo   %CD%
  echo Put this .bat in the same folder as %PAGE%.
  pause
  exit /b 1
)

set "PY="
where python >nul 2>&1 && set "PY=python"
if not defined PY (
  where py >nul 2>&1 && set "PY=py"
)
if not defined PY (
  echo Python is not installed, or it is not on PATH.
  echo Install from https://www.python.org/downloads/
  echo Tick "Add python.exe to PATH", then run this .bat again.
  pause
  exit /b 1
)

echo Serving %CD%
echo Opening http://127.0.0.1:8080/%PAGE%
echo Keep this window open. Close it or press Ctrl+C to stop.
echo.

start "" "http://127.0.0.1:8080/%PAGE%"
"%PY%" -m http.server 8080
if errorlevel 1 (
  echo Server failed. Is port 8080 already in use?
  pause
)
