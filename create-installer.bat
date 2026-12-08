@echo off
rem Baut OfficeCompanion als installierbare App: deployment\dist\
rem   OfficeCompanion-Setup-<version>.exe     Setup-Assistent (ohne Administratorrechte)
rem   OfficeCompanion-<version>-win-x64.zip   zum Entpacken
rem Die Version steht in backend\pom.xml. Optional: create-installer.bat -RunTests
rem Braucht auf diesem Rechner JDK 21 und Node.js (einmal start.bat ausfuehren reicht).
set "PSModulePath="
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0deployment\build.ps1" %*
echo.
pause
