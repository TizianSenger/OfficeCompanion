# Zeigt die Google-Gemini-Modelle, die mit dem Key aus der .env verfügbar sind (für GOOGLE_MODEL und
# GOOGLE_EMBEDDING_MODEL in der .env). Aufruf: scripts\list-google-models.bat
. (Join-Path $PSScriptRoot 'lib.ps1')
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }
Initialize-Proxy

$root = Split-Path -Parent $PSScriptRoot
$envFile = Read-DotEnv (Join-Path $root '.env')
$key = $envFile['GOOGLE_API_KEY']
if (-not $key) {
    Write-Warn2 'No GOOGLE_API_KEY in .env - copy .env.example to .env and paste your key.'
    exit 1
}
try {
    $r = Invoke-RestMethod -Uri ($GeminiBaseUrl + 'models') -Headers @{ Authorization = "Bearer $key" } -TimeoutSec 15
} catch {
    Write-Warn2 "Request failed: $($_.Exception.Message)"
    exit 1
}
$ids = $r.data | ForEach-Object { "$($_.id)" -replace '^models/', '' } | Sort-Object
Write-Step 'Chat models (GOOGLE_MODEL) - small and fast is enough: *flash-lite*'
$ids | Where-Object { $_ -like 'gemini-*' -and $_ -notlike '*embedding*' -and $_ -notmatch 'image|tts|audio|live' } |
    ForEach-Object { Write-Info $_ }
Write-Step 'Embedding models (GOOGLE_EMBEDDING_MODEL)'
$ids | Where-Object { $_ -like '*embedding*' } | ForEach-Object { Write-Info $_ }
Write-Host ''
Write-Info "Current .env: GOOGLE_MODEL=$($envFile['GOOGLE_MODEL'])  GOOGLE_EMBEDDING_MODEL=$($envFile['GOOGLE_EMBEDDING_MODEL'])"
