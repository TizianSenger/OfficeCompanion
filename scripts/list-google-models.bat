@echo off
rem Lists the Google Gemini models available with the key from .env (see .env.example).
setlocal
set "PSModulePath="
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0list-google-models.ps1"
pause
