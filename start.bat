@echo off
rem Starts OfficeCompanion. The first time it checks everything and downloads what is missing
rem (JDK/Node if needed, whisper.cpp, Piper, speech and face models) - this takes a while once.
rem After that it starts within seconds. Language models are never downloaded (choose one in the app).
rem Behind a company proxy: see README.md, section "Proxy". Details: scripts\start.ps1, scripts\setup.ps1
setlocal
cd /d "%~dp0"

rem Started from PowerShell 7, Windows PowerShell would otherwise inherit a foreign module path.
set "PSModulePath="

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start.ps1" %*
if errorlevel 1 (
    echo.
    echo Start failed - see the messages above.
    pause
    exit /b 1
)
timeout /t 5 >nul
exit /b 0
