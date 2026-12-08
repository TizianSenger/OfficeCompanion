@echo off
rem Startet OfficeCompanion. Prueft beim ersten Mal alles und laedt Fehlendes herunter
rem (JDK/Node falls noetig, whisper.cpp, Piper, Modelle, Ollama-Modelle) - das dauert einmalig.
rem Danach startet es in wenigen Sekunden. Details: scripts\start.ps1 und scripts\setup.ps1
setlocal
cd /d "%~dp0"

rem Aus PowerShell 7 gestartet, erbt Windows PowerShell sonst einen fremden Modulpfad.
set "PSModulePath="

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start.ps1" %*
if errorlevel 1 (
    echo.
    echo Start fehlgeschlagen - siehe Meldungen oben.
    pause
    exit /b 1
)
timeout /t 5 >nul
exit /b 0
