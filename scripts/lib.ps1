# Gemeinsame Hilfsfunktionen für setup.ps1, start.ps1 und deployment\build.ps1.
# Einbinden mit:  . (Join-Path $PSScriptRoot 'lib.ps1')
#
# Jeder Download wird gegen eine SHA-256-Prüfsumme geprüft (GitHub-Release-"digest",
# Hugging-Face-LFS-Hash oder die SHASUMS-Datei des Herstellers).
#
# Proxy (z. B. am Arbeitsrechner): HTTPS_PROXY, falls gesetzt, sonst der Proxy aus den Windows-
# Einstellungen. Angemeldet wird mit dem Windows-Konto (Negotiate/Kerberos/NTLM), wie im Browser.

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # Invoke-WebRequest ist mit Fortschrittsbalken sehr langsam
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$script:UserAgent = 'OfficeCompanion-Setup'
$script:ProxyUrl = $null

function Write-Step([string]$text) {
    Write-Host ''
    Write-Host "==> $text" -ForegroundColor Cyan
}

function Write-Ok([string]$text) { Write-Host "    OK  $text" -ForegroundColor Green }
function Write-Info([string]$text) { Write-Host "        $text" }
function Write-Warn2([string]$text) { Write-Host "    !   $text" -ForegroundColor Yellow }

function Invoke-Maven {
    param([string]$BackendDir, [string[]]$Arguments)
    $maven = Get-Command mvn.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($maven) {
        Write-Info "Using installed Maven: $($maven.Source)"
        & $maven.Source @Arguments 2>&1 | Write-Host
    } else {
        & (Join-Path $BackendDir 'mvnw.cmd') @Arguments 2>&1 | Write-Host
    }
    return $LASTEXITCODE
}

# Proxy ermitteln: HTTPS_PROXY oder Windows-Einstellungen. Anmeldung mit dem Windows-Konto.
function Initialize-Proxy {
    $explicit = if ($env:HTTPS_PROXY) { $env:HTTPS_PROXY } elseif ($env:https_proxy) { $env:https_proxy } else { $null }
    if ($explicit) {
        $script:ProxyUrl = $explicit
    } else {
        try {
            $target = [Uri]'https://github.com'
            $sys = [Net.WebRequest]::GetSystemWebProxy()
            $proxy = $sys.GetProxy($target)
            if ($proxy -and $proxy.AbsoluteUri -ne $target.AbsoluteUri) { $script:ProxyUrl = $proxy.AbsoluteUri.TrimEnd('/') }
        } catch { }
    }
    # Für Invoke-WebRequest/Invoke-RestMethod: Proxy mit Windows-Anmeldung
    [Net.WebRequest]::DefaultWebProxy.Credentials = [Net.CredentialCache]::DefaultNetworkCredentials
    if ($script:ProxyUrl) {
        $wp = New-Object Net.WebProxy($script:ProxyUrl)
        $wp.Credentials = [Net.CredentialCache]::DefaultNetworkCredentials
        # Lokale Dienste (Ollama, whisper-server …) nie über den Proxy
        $wp.BypassProxyOnLocal = $true
        # ... und Rechner im eigenen Netz (z. B. das Sprachmodell auf einem zweiten Rechner)
        $wp.BypassList = @('127\.0\.0\.1', 'localhost', '\[::1\]', '10\..*', '192\.168\..*', '172\.(1[6-9]|2[0-9]|3[01])\..*')
        [Net.WebRequest]::DefaultWebProxy = $wp
        # Auch für uv/pip (die können sich allerdings nur ohne bzw. mit Basic-Anmeldung am Proxy anmelden)
        if (-not $env:HTTPS_PROXY) { $env:HTTPS_PROXY = $script:ProxyUrl }
        if (-not $env:NO_PROXY) { $env:NO_PROXY = '127.0.0.1,localhost' }
        Write-Info "Using proxy $($script:ProxyUrl) (signed in with your Windows account)"
    }
}

# ONNX Runtime (Gesichtserkennung) braucht die Visual-C++-Laufzeit ab 14.40. Ältere JDKs (z. B. Temurin
# 21.0.3) bringen in ihrem bin-Ordner eine ältere msvcp140.dll mit; die wird zuerst geladen und das Backend
# stürzt beim Start der Gesichtserkennung ab (EXCEPTION_ACCESS_VIOLATION in msvcp140.dll).
function Get-JdkVcRuntimeVersion([string]$JavaExe) {
    $dll = Join-Path (Split-Path $JavaExe) 'msvcp140.dll'
    if (-not (Test-Path $dll)) { $dll = Join-Path $env:SystemRoot 'System32\msvcp140.dll' }
    if (-not (Test-Path $dll)) { return $null }
    try { return [version](((Get-Item $dll).VersionInfo.FileVersion -split '\s')[0]) } catch { return $null }
}

function Test-JdkVcRuntime([string]$JavaExe) {
    $v = Get-JdkVcRuntimeVersion $JavaExe
    return ($null -ne $v) -and ($v -ge [version]'14.40')
}

# SHA-256 mit .NET (Get-FileHash fehlt, wenn Windows PowerShell aus PowerShell 7 gestartet wird).
function Get-Sha256([string]$path) {
    $stream = [IO.File]::OpenRead($path)
    try {
        $sha = [Security.Cryptography.SHA256]::Create()
        return ([BitConverter]::ToString($sha.ComputeHash($stream)) -replace '-', '').ToLowerInvariant()
    } finally {
        $stream.Dispose()
    }
}

function Format-Size([long]$bytes) {
    if ($bytes -ge 1GB) { return '{0:N1} GB' -f ($bytes / 1GB) }
    return '{0:N0} MB' -f ($bytes / 1MB)
}

# Lädt $Url nach $File und prüft die Prüfsumme. Ein abgebrochener Download wird fortgesetzt,
# eine schon vollständige Datei wiederverwendet.
function Save-CheckedDownload {
    param(
        [Parameter(Mandatory)][string]$Url,
        [Parameter(Mandatory)][string]$File,
        [string]$Sha256,
        [string]$What = (Split-Path $File -Leaf),
        [long]$Size = 0
    )
    $expected = if ($Sha256) { $Sha256.ToLowerInvariant() -replace '^sha256:', '' } else { $null }
    if ($expected -and $expected -notmatch '^[0-9a-f]{64}$') {
        throw "Invalid SHA-256 for $What. The checksum source did not return a valid 64-character hash; check network/proxy access and retry."
    }
    if ((Test-Path $File) -and $expected -and (Get-Sha256 $File) -eq $expected) {
        Write-Ok "$What already downloaded"
        return
    }
    New-Item -ItemType Directory -Force (Split-Path $File) | Out-Null
    $part = "$File.part"
    $sizeText = if ($Size -gt 0) { " ($(Format-Size $Size))" } else { '' }
    Write-Info "Downloading $What$sizeText ..."
    Write-Info $Url
    $curl = Join-Path $env:SystemRoot 'System32\curl.exe'
    if (Test-Path $curl) {
        # curl kann fortsetzen (-C -) und zeigt einen Fortschrittsbalken; am Proxy mit Windows-Anmeldung.
        $proxyArgs = if ($script:ProxyUrl) { @('--proxy', $script:ProxyUrl, '--proxy-negotiate', '--proxy-user', ':') } else { @() }
        & $curl -L --fail --retry 3 --retry-delay 2 -C - --ssl-revoke-best-effort --progress-bar -A $script:UserAgent @proxyArgs -o $part $Url
        if ($LASTEXITCODE -ne 0) {
            Write-Warn2 "curl failed (exit code $LASTEXITCODE) - trying again with PowerShell ..."
            Remove-Item $part -ErrorAction SilentlyContinue
            Invoke-WebRequest -Uri $Url -OutFile $part -UseBasicParsing -UserAgent $script:UserAgent
        }
    } else {
        Invoke-WebRequest -Uri $Url -OutFile $part -UseBasicParsing -UserAgent $script:UserAgent
    }
    if ($expected) {
        $actual = Get-Sha256 $part
        if ($actual -ne $expected) {
            Remove-Item $part -Force
            throw "Checksum mismatch for $What (expected $expected, got $actual) - the download is damaged or was altered."
        }
        Write-Ok "$What downloaded, checksum OK"
    } else {
        Write-Ok "$What downloaded"
    }
    Move-Item $part $File -Force
}

function Invoke-Json([string]$Url) {
    return Invoke-RestMethod -Uri $Url -UseBasicParsing -UserAgent $script:UserAgent -Headers @{ Accept = 'application/json' }
}

# Neuestes Release-Asset eines GitHub-Repos, dessen Name auf $Pattern passt (sucht auch ältere Releases,
# weil manche Projekte nicht an jedes Release Binärdateien hängen).
function Get-GitHubAsset([string]$Repo, [string]$Pattern, [switch]$AllowPrerelease) {
    $releases = Invoke-Json "https://api.github.com/repos/$Repo/releases?per_page=20"
    foreach ($release in $releases) {
        if ($release.draft -or ($release.prerelease -and -not $AllowPrerelease)) { continue }
        $asset = $release.assets | Where-Object { $_.name -match $Pattern } | Select-Object -First 1
        if ($asset) {
            return [pscustomobject]@{
                Tag = $release.tag_name; Name = $asset.name; Url = $asset.browser_download_url
                Sha256 = $asset.digest; Size = [long]$asset.size
            }
        }
    }
    throw "No release asset '$Pattern' found in github.com/$Repo."
}

# Datei aus einem Hugging-Face-Repo mit ihrer LFS-Prüfsumme.
function Get-HfFile([string]$Repo, [string]$Path) {
    $dir = Split-Path $Path -Parent
    $dir = if ($dir) { '/' + ($dir -replace '\\', '/') } else { '' }
    $entries = Invoke-Json "https://huggingface.co/api/models/$Repo/tree/main$dir"
    $entry = $entries | Where-Object { $_.path -eq ($Path -replace '\\', '/') } | Select-Object -First 1
    if (-not $entry) { throw "File $Path not found in the Hugging Face repository $Repo." }
    $sha = if ($entry.lfs) { $entry.lfs.oid } else { $null }
    $size = if ($entry.lfs) { [long]$entry.lfs.size } else { [long]$entry.size }
    return [pscustomobject]@{
        Url = "https://huggingface.co/$Repo/resolve/main/$($Path -replace '\\', '/')"
        Sha256 = $sha; Size = $size
    }
}

function Expand-ZipTo([string]$Zip, [string]$Destination) {
    if (Test-Path $Destination) { Remove-Item $Destination -Recurse -Force }
    New-Item -ItemType Directory -Force $Destination | Out-Null
    $tar = Join-Path $env:SystemRoot 'System32\tar.exe'
    if (Test-Path $tar) {
        & $tar -xf $Zip -C $Destination
        if ($LASTEXITCODE -ne 0) { throw "Extracting $Zip failed." }
    } else {
        Expand-Archive -Path $Zip -DestinationPath $Destination -Force
    }
}

function Test-NvidiaGpu {
    try {
        return [bool](Get-CimInstance Win32_VideoController | Where-Object { $_.Name -match 'NVIDIA' })
    } catch {
        return $false
    }
}

# Adresse auf diesem Rechner?
function Test-LocalUrl([string]$Url) {
    try { return ([Uri]$Url).Host -in @('127.0.0.1', 'localhost', '::1', '[::1]') } catch { return $true }
}

function Test-HttpOk([string]$Url) {
    try {
        $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
        return $r.StatusCode -eq 200
    } catch {
        return $false
    }
}

# Liest einen Wert aus der Konfiguration (Pfad wie 'llm.model'), sonst aus den Standardwerten.
function Get-Setting($Config, $Defaults, [string]$Path) {
    foreach ($source in @($Config, $Defaults)) {
        $node = $source.officecompanion
        foreach ($part in $Path.Split('.')) {
            if ($null -eq $node) { break }
            $node = $node.$part
        }
        if ($null -ne $node -and "$node" -ne '') { return $node }
    }
    return $null
}

# ---- .env (nur Entwicklungsrechner: Google Gemini zum Testen, siehe .env.example) ------------------
$GeminiBaseUrl = 'https://generativelanguage.googleapis.com/v1beta/openai/'

# Liest KEY=VALUE-Zeilen (# = Kommentar). Gibt eine Hashtable zurück; leer, wenn es keine .env gibt.
function Read-DotEnv([string]$Path) {
    $values = @{}
    if (-not (Test-Path $Path)) { return $values }
    foreach ($line in Get-Content -Path $Path -Encoding UTF8) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#') -or -not $t.Contains('=')) { continue }
        $i = $t.IndexOf('=')
        $key = $t.Substring(0, $i).Trim()
        $value = $t.Substring($i + 1).Trim().Trim('"').Trim("'")
        $values[$key] = $value
    }
    return $values
}

# Google Gemini als Sprachmodell einschalten, wenn die .env einen Key enthält (Umgebungsvariablen
# überschreiben config.json; OC_CLOUD_LLM gibt die sonst gesperrte Internetadresse frei).
function Enable-GeminiFromDotEnv([string]$Root) {
    foreach ($name in 'OC_CLOUD_LLM', 'OFFICECOMPANION_LLM_PROVIDER', 'OFFICECOMPANION_LLM_BASEURL',
            'OFFICECOMPANION_LLM_APIKEY', 'OFFICECOMPANION_LLM_MODEL', 'OFFICECOMPANION_MEMORY_EMBEDDINGMODEL') {
        Remove-Item "Env:\$name" -ErrorAction SilentlyContinue
    }
    $envFile = Read-DotEnv (Join-Path $Root '.env')
    $key = $envFile['GOOGLE_API_KEY']
    if (-not $key -or $envFile['GOOGLE_ENABLED'] -eq '0') { return $false }
    $model = if ($envFile['GOOGLE_MODEL']) { $envFile['GOOGLE_MODEL'] } else { 'gemini-3.5-flash-lite' }
    $embed = if ($envFile['GOOGLE_EMBEDDING_MODEL']) { $envFile['GOOGLE_EMBEDDING_MODEL'] } else { 'gemini-embedding-001' }
    $env:OC_CLOUD_LLM = '1'
    $env:OFFICECOMPANION_LLM_PROVIDER = 'openai'
    $env:OFFICECOMPANION_LLM_BASEURL = $GeminiBaseUrl
    $env:OFFICECOMPANION_LLM_APIKEY = $key
    $env:OFFICECOMPANION_LLM_MODEL = $model
    $env:OFFICECOMPANION_MEMORY_EMBEDDINGMODEL = $embed
    Write-Warn2 "Language model: Google Gemini ($model) from .env - what is said goes to Google. For testing only."
    return $true
}
