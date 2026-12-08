@echo off
setlocal

rem Legt OfficeCompanion unter C:\dev\git\OfficeCompanion aus und uebernimmt
rem den aktuellen Projektstand aus Git (neuester Stand des Branches).
rem Aufruf: setup-officecompanion-clone.bat [Zielordner] [Proxy] [Commit (optional)]

set "TARGET=%~1"
if "%TARGET%"=="" set "TARGET=C:\dev\git\OfficeCompanion"

set "PROXY=%~2"
if "%PROXY%"=="" set "PROXY=http://prx-p-l-man-01.bosys.otn.m.dasa.de:3128"

set "REPO_URL=https://github.com/TizianSenger/OfficeCompanion.git"
set "BRANCH=feature/grundgeruest-sprachkette"
rem Standard: neuester Stand des Branches. Optional ein bestimmter Commit als 3. Parameter.
set "COMMIT=%~3"
if "%COMMIT%"=="" set "COMMIT=origin/%BRANCH%"

where git >nul 2>&1
if errorlevel 1 (
    echo FEHLER: Git ist nicht installiert oder nicht im PATH.
    echo Git for Windows installieren, danach dieses Skript erneut starten.
    exit /b 1
)

for %%I in ("%TARGET%") do set "PARENT=%%~dpI"
if not exist "%PARENT%" mkdir "%PARENT%"
if errorlevel 1 (
    echo FEHLER: Zielordner konnte nicht erstellt werden: %PARENT%
    exit /b 1
)

rem Nur fuer diesen Prozess; dauerhaft wird der Proxy im Repository gespeichert.
set "HTTPS_PROXY=%PROXY%"
set "HTTP_PROXY=%PROXY%"

if exist "%TARGET%\.git" goto update_existing

if exist "%TARGET%" (
    echo FEHLER: Der Zielordner existiert, ist aber kein Git-Repository:
    echo %TARGET%
    exit /b 1
)

mkdir "%TARGET%"
if errorlevel 1 (
    echo FEHLER: Zielordner konnte nicht erstellt werden: %TARGET%
    exit /b 1
)
rmdir "%TARGET%"

echo Klone Repository nach %TARGET%...
git -c "http.proxy=%PROXY%" -c http.proxyAuthMethod=negotiate -c http.emptyAuth=true clone --branch "%BRANCH%" "%REPO_URL%" "%TARGET%"
if errorlevel 1 (
    echo.
    echo FEHLER: Clone fehlgeschlagen.
    echo Bei SSL-Zertifikatsproblemen einmal ausfuehren:
    echo git config --global http.sslBackend schannel
    echo Danach dieses Skript erneut starten.
    exit /b 1
)
goto configure_checkout

:update_existing
echo Verwende vorhandenes Repository: %TARGET%
git -C "%TARGET%" status --porcelain | findstr . >nul
if not errorlevel 1 goto dirty_repository

echo Aktualisiere Herkunfts-Repositorium...
git -C "%TARGET%" -c "http.proxy=%PROXY%" -c http.proxyAuthMethod=negotiate -c http.emptyAuth=true fetch --prune origin
if errorlevel 1 (
    echo FEHLER: fetch fehlgeschlagen.
    exit /b 1
)
goto configure_checkout

:dirty_repository
echo FEHLER: Das Repository hat lokale Aenderungen. Bitte zuerst sichern/commiten oder loeschen.
git -C "%TARGET%" status --short
exit /b 1

:configure_checkout
echo Konfiguriere Repository-Proxy...
git -C "%TARGET%" config --local http.proxy "%PROXY%"
git -C "%TARGET%" config --local http.proxyAuthMethod negotiate
git -C "%TARGET%" config --local http.emptyAuth true

rem Setzt den lokalen Branch auf den gewuenschten Stand (Standard: neuester Stand von origin).
echo Wechsle zu Branch %BRANCH% und Commit %COMMIT%...
git -C "%TARGET%" checkout -B "%BRANCH%" "%COMMIT%"
if errorlevel 1 (
    echo FEHLER: Gewuenschter Branch/Commit konnte nicht ausgecheckt werden.
    exit /b 1
)

git -C "%TARGET%" submodule update --init --recursive
if errorlevel 1 (
    echo FEHLER: Submodule konnten nicht aktualisiert werden.
    exit /b 1
)

echo.
echo Fertig:
git -C "%TARGET%" remote -v
git -C "%TARGET%" branch --show-current
git -C "%TARGET%" rev-parse HEAD
git -C "%TARGET%" status --short
exit /b 0
