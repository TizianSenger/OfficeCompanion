# Beendet eine noch laufende OfficeCompanion-Instanz aus diesem Ordner (Electron, Backend,
# whisper-server, Piper) – z. B. nach einem Absturz oder vor einem Neustart mit neuem Code.
param([string]$HomeDir = '')
$ErrorActionPreference = 'SilentlyContinue'
$root = Split-Path -Parent $PSScriptRoot
if (-not $HomeDir) { $HomeDir = Join-Path $root 'runtime' }

$patterns = @(
    [regex]::Escape((Join-Path $root 'frontend\node_modules\electron')),
    [regex]::Escape((Join-Path $root 'backend\target\officecompanion-backend')),
    [regex]::Escape((Join-Path $HomeDir 'tools'))
)
$procs = Get-CimInstance Win32_Process | Where-Object {
    $cmd = "$($_.ExecutablePath) $($_.CommandLine)"
    $_.ProcessId -ne $PID -and ($patterns | Where-Object { $cmd -match $_ })
}
foreach ($p in $procs) {
    Write-Host "Stopping old instance: $($p.Name) (PID $($p.ProcessId))"
    Stop-Process -Id $p.ProcessId -Force
}
exit 0
