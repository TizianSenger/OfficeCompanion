# Prüft alles, was OfficeCompanion zur Laufzeit braucht, und lädt Fehlendes herunter:
#
#   tools\whisper\        whisper.cpp-Server (CUDA-Build bei NVIDIA-GPU, sonst CPU)
#   tools\uv\, tools\python\, tools\piper-venv\   Piper-TTS (eigene Python-Umgebung über uv)
#   models\whisper\       Whisper-Modell (Standard: large-v3-turbo)
#   models\piper\         Piper-Stimme (Standard: de_DE-thorsten-high)
#   Ollama + Modelle      LLM (Standard: qwen3.6:35b-a3b) und Embedding-Modell (bge-m3)
#   config.json           Konfiguration (wird beim ersten Mal aus config\default-config.json angelegt)
#
# Ist alles da, ist das Skript in wenigen Sekunden durch. Es wird von start.bat (Entwicklung)
# und von der installierten App bei jedem Start aufgerufen.
param(
    # Datenordner. Standard: <repo>\runtime
    [string]$HomeDir = '',
    # Wird von der installierten App übergeben (keine Entwicklungs-Schritte).
    [switch]$NoBuild
)
. (Join-Path $PSScriptRoot 'lib.ps1')
# Umlaute korrekt ausgeben (auch wenn die App die Ausgabe mitliest)
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }

$root = Split-Path -Parent $PSScriptRoot
if (-not $HomeDir) { $HomeDir = Join-Path $root 'runtime' }
$HomeDir = [IO.Path]::GetFullPath($HomeDir)
$tools = Join-Path $HomeDir 'tools'
$models = Join-Path $HomeDir 'models'
$downloads = Join-Path $HomeDir 'downloads'
New-Item -ItemType Directory -Force $HomeDir, $tools, $models, $downloads | Out-Null

$PiperVersion = '1.9.0'
$PythonVersion = '3.12'

Write-Host "OfficeCompanion - Einrichtung (Datenordner: $HomeDir)"

# ---- Konfiguration ---------------------------------------------------------------------------
Write-Step 'Konfiguration'
$defaultsFile = Join-Path $root 'config\default-config.json'
$configFile = Join-Path $HomeDir 'config.json'
$defaults = Get-Content $defaultsFile -Raw -Encoding UTF8 | ConvertFrom-Json
$firstRun = -not (Test-Path $configFile)
if ($firstRun) {
    Copy-Item $defaultsFile $configFile
    Write-Ok "config.json angelegt: $configFile"
} else {
    Write-Ok "config.json vorhanden"
}
$config = Get-Content $configFile -Raw -Encoding UTF8 | ConvertFrom-Json

function Save-Config {
    $json = $config | ConvertTo-Json -Depth 10
    [IO.File]::WriteAllText($configFile, $json, (New-Object Text.UTF8Encoding($false)))
}

# ---- Visual C++ Laufzeit (für whisper.cpp) ---------------------------------------------------
Write-Step 'Visual C++ Laufzeitbibliotheken'
$sys = Join-Path $env:SystemRoot 'System32'
if ((Test-Path (Join-Path $sys 'vcruntime140.dll')) -and (Test-Path (Join-Path $sys 'msvcp140.dll')) -and
        (Test-Path (Join-Path $sys 'vcruntime140_1.dll'))) {
    Write-Ok 'vorhanden'
} else {
    $vc = Join-Path $downloads 'vc_redist.x64.exe'
    Save-CheckedDownload -Url 'https://aka.ms/vs/17/release/vc_redist.x64.exe' -File $vc -What 'Visual C++ Redistributable'
    Write-Info 'Installiere (Windows fragt nach Administratorrechten) ...'
    $p = Start-Process $vc -ArgumentList '/install', '/quiet', '/norestart' -Verb RunAs -Wait -PassThru
    if ($p.ExitCode -notin 0, 1638, 3010) { throw "Visual C++ Redistributable: Installation fehlgeschlagen (Exit-Code $($p.ExitCode))." }
    Write-Ok 'installiert'
}

# ---- whisper.cpp ------------------------------------------------------------------------------
Write-Step 'Spracherkennung: whisper.cpp'
$whisperDir = Join-Path $tools 'whisper'
$whisperExe = Join-Path $whisperDir 'whisper-server.exe'
$variantFile = Join-Path $whisperDir '.variant'
$wantedVariant = "$(Get-Setting $config $defaults 'setup.whisper-variant')"
if ($wantedVariant -notin 'cuda', 'cpu') { $wantedVariant = if (Test-NvidiaGpu) { 'cuda' } else { 'cpu' } }
$haveVariant = if (Test-Path $variantFile) { (Get-Content $variantFile -Raw).Trim() } else { '' }
# Fiel der CUDA-Build beim Selbsttest durch, bleibt es bei CPU (Marker .cuda-failed).
if ($wantedVariant -eq 'cuda' -and (Test-Path (Join-Path $whisperDir '.cuda-failed'))) { $wantedVariant = 'cpu' }

function Install-Whisper([string]$variant) {
    $pattern = if ($variant -eq 'cuda') {
        '^whisper-(bin-win-cuda-12\.4\.0-x64|cublas-12\.4\.0-bin-x64)\.zip$'
    } else {
        '^whisper-blas-bin-x64\.zip$'
    }
    # whisper.cpp hängt die Windows-Builds an automatische Build-Releases (als "prerelease" markiert).
    $asset = Get-GitHubAsset 'ggml-org/whisper.cpp' $pattern -AllowPrerelease
    $zip = Join-Path $downloads $asset.Name
    Save-CheckedDownload -Url $asset.Url -File $zip -Sha256 $asset.Sha256 -Size $asset.Size -What "whisper.cpp $($asset.Tag) ($variant)"
    $tmp = Join-Path $downloads 'whisper-extract'
    Expand-ZipTo $zip $tmp
    $server = Get-ChildItem $tmp -Recurse -Filter 'whisper-server.exe' | Select-Object -First 1
    if (-not $server) { throw "whisper-server.exe nicht im Archiv $($asset.Name) gefunden." }
    if (Test-Path $whisperDir) { Remove-Item $whisperDir -Recurse -Force }
    New-Item -ItemType Directory -Force $whisperDir | Out-Null
    Copy-Item (Join-Path $server.DirectoryName '*') $whisperDir -Recurse -Force
    Remove-Item $tmp -Recurse -Force
    Set-Content $variantFile $variant -Encoding ASCII
    Remove-Item $zip -Force   # Archiv wird nicht mehr gebraucht (der CUDA-Build ist ~700 MB)
    Write-Ok "whisper.cpp $($asset.Tag) ($variant) installiert"
}

if ((Test-Path $whisperExe) -and $haveVariant -eq $wantedVariant) {
    Write-Ok "whisper-server vorhanden ($haveVariant)"
} else {
    Install-Whisper $wantedVariant
}

# ---- Whisper-Modell ---------------------------------------------------------------------------
$whisperModel = "$(Get-Setting $config $defaults 'stt.model-file')"
$whisperModelFile = Join-Path $models "whisper\$whisperModel"
if (Test-Path $whisperModelFile) {
    Write-Ok "Whisper-Modell $whisperModel vorhanden"
} else {
    $file = Get-HfFile 'ggerganov/whisper.cpp' $whisperModel
    Save-CheckedDownload -Url $file.Url -File $whisperModelFile -Sha256 $file.Sha256 -Size $file.Size -What "Whisper-Modell $whisperModel"
}

# Selbsttest: Läuft der Build auf dieser GPU? (Bei neuen GPUs wie der RTX 50er-Serie muss CUDA die
# Kernel beim ersten Mal übersetzen; schlägt das fehl, wird auf den CPU-Build gewechselt.)
$testedFile = Join-Path $whisperDir '.selftest-ok'
if (-not (Test-Path $testedFile)) {
    Write-Info 'Selbsttest der Spracherkennung (beim ersten Mal kann das eine Minute dauern) ...'
    $wav = Join-Path $downloads 'selftest.wav'
    $samples = 16000
    $bytes = New-Object byte[] (44 + $samples * 2)
    $w = New-Object IO.BinaryWriter([IO.MemoryStream]::new($bytes))
    $w.Write([Text.Encoding]::ASCII.GetBytes('RIFF')); $w.Write([int](36 + $samples * 2)); $w.Write([Text.Encoding]::ASCII.GetBytes('WAVEfmt '))
    $w.Write([int]16); $w.Write([int16]1); $w.Write([int16]1); $w.Write([int]16000); $w.Write([int]32000); $w.Write([int16]2); $w.Write([int16]16)
    $w.Write([Text.Encoding]::ASCII.GetBytes('data')); $w.Write([int]($samples * 2)); $w.Flush()
    [IO.File]::WriteAllBytes($wav, $bytes)
    $cli = Join-Path $whisperDir 'whisper-cli.exe'
    $p = Start-Process $cli -ArgumentList '-m', "`"$whisperModelFile`"", '-f', "`"$wav`"", '-l', 'de', '-np' `
        -NoNewWindow -Wait -PassThru -RedirectStandardOutput (Join-Path $downloads 'selftest.out') -RedirectStandardError (Join-Path $downloads 'selftest.err')
    if ($p.ExitCode -eq 0) {
        Set-Content $testedFile 'ok' -Encoding ASCII
        Write-Ok 'Spracherkennung funktioniert'
    } elseif ((Get-Content $variantFile -Raw).Trim() -eq 'cuda') {
        Write-Warn2 "CUDA-Build läuft auf dieser GPU nicht (Exit-Code $($p.ExitCode)) - wechsle auf den CPU-Build."
        Get-Content (Join-Path $downloads 'selftest.err') -Tail 5 | ForEach-Object { Write-Info $_ }
        Install-Whisper 'cpu'
        Set-Content (Join-Path $whisperDir '.cuda-failed') 'x' -Encoding ASCII
        Set-Content $testedFile 'ok' -Encoding ASCII
    } else {
        Get-Content (Join-Path $downloads 'selftest.err') -Tail 10 | ForEach-Object { Write-Info $_ }
        throw "whisper.cpp startet nicht (Exit-Code $($p.ExitCode))."
    }
    Remove-Item $wav, (Join-Path $downloads 'selftest.out'), (Join-Path $downloads 'selftest.err') -ErrorAction SilentlyContinue
}

# ---- Piper (Sprachausgabe) --------------------------------------------------------------------
Write-Step 'Sprachausgabe: Piper'
$uvDir = Join-Path $tools 'uv'
$uv = Join-Path $uvDir 'uv.exe'
$venv = Join-Path $tools 'piper-venv'
$venvPython = Join-Path $venv 'Scripts\python.exe'
$piperMarker = Join-Path $venv '.piper-version'
$piperOk = (Test-Path $venvPython) -and (Test-Path $piperMarker) -and ((Get-Content $piperMarker -Raw).Trim() -eq $PiperVersion)
if ($piperOk) {
    Write-Ok "Piper $PiperVersion vorhanden"
} else {
    if (-not (Test-Path $uv)) {
        $asset = Get-GitHubAsset 'astral-sh/uv' '^uv-x86_64-pc-windows-msvc\.zip$'
        $zip = Join-Path $downloads $asset.Name
        Save-CheckedDownload -Url $asset.Url -File $zip -Sha256 $asset.Sha256 -Size $asset.Size -What "uv $($asset.Tag)"
        Expand-ZipTo $zip $uvDir
        Remove-Item $zip -Force
    }
    # uv holt ein eigenes Python in tools\python – das System-Python bleibt unberührt.
    $env:UV_PYTHON_INSTALL_DIR = Join-Path $tools 'python'
    $env:UV_CACHE_DIR = Join-Path $tools 'uv-cache'
    $env:UV_PYTHON_PREFERENCE = 'only-managed'
    if (Test-Path $venv) { Remove-Item $venv -Recurse -Force }
    Write-Info "Lege Python-Umgebung an (Python $PythonVersion) ..."
    & $uv venv $venv --python $PythonVersion --quiet
    if ($LASTEXITCODE -ne 0) { throw 'uv venv fehlgeschlagen.' }
    Write-Info "Installiere piper-tts $PiperVersion ..."
    & $uv pip install --python $venvPython --quiet "piper-tts[http]==$PiperVersion"
    if ($LASTEXITCODE -ne 0) { throw 'Installation von piper-tts fehlgeschlagen.' }
    Set-Content $piperMarker $PiperVersion -Encoding ASCII
    Remove-Item (Join-Path $tools 'uv-cache') -Recurse -Force -ErrorAction SilentlyContinue
    Write-Ok "Piper $PiperVersion installiert"
}

$voice = "$(Get-Setting $config $defaults 'tts.piper.voice')"
$voiceFile = Join-Path $models "piper\$voice.onnx"
if ((Test-Path $voiceFile) -and (Test-Path "$voiceFile.json")) {
    Write-Ok "Stimme $voice vorhanden"
} else {
    # Name wie de_DE-thorsten-high  ->  de/de_DE/thorsten/high/de_DE-thorsten-high.onnx
    if ($voice -notmatch '^(([a-z]{2,3})_[A-Z]{2})-(.+)-(x_low|low|medium|high)$') { throw "Ungültiger Stimmenname: $voice" }
    $voicePath = "$($Matches[2])/$($Matches[1])/$($Matches[3])/$($Matches[4])/$voice"
    $onnx = Get-HfFile 'rhasspy/piper-voices' "$voicePath.onnx"
    $json = Get-HfFile 'rhasspy/piper-voices' "$voicePath.onnx.json"
    Save-CheckedDownload -Url $onnx.Url -File $voiceFile -Sha256 $onnx.Sha256 -Size $onnx.Size -What "Stimme $voice"
    Save-CheckedDownload -Url $json.Url -File "$voiceFile.json" -What "Stimme $voice (Konfiguration)"
}

# ---- Gesichtserkennung: SCRFD + ArcFace (InsightFace buffalo_l) ------------------------------
Write-Step 'Gesichtserkennung: SCRFD + ArcFace'
$faceDir = Join-Path $models 'face'
# Aus dem Archiv werden nur Detektor und Merkmalsmodell gebraucht (keine Alters-/Geschlechtsschätzung).
$faceModels = [ordered]@{
    'det_10g.onnx'   = '5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91'
    'w600k_r50.onnx' = '4c06341c33c2ca1f86781dab0e829f88ad5b64be9fba56e56bc9ebdefc619e43'
}
$missing = @($faceModels.Keys | Where-Object { -not (Test-Path (Join-Path $faceDir $_)) })
if (-not $missing) {
    Write-Ok 'Gesichtsmodelle vorhanden'
} else {
    $zip = Join-Path $downloads 'buffalo_l.zip'
    Save-CheckedDownload -Url 'https://github.com/deepinsight/insightface/releases/download/v0.7/buffalo_l.zip' -File $zip `
        -Sha256 '80ffe37d8a5940d59a7384c201a2a38d4741f2f3c51eef46ebb28218a7b0ca2f' -Size 288621354 -What 'InsightFace buffalo_l'
    New-Item -ItemType Directory -Force $faceDir | Out-Null
    $tar = Join-Path $env:SystemRoot 'System32\tar.exe'
    & $tar -xf $zip -C $faceDir @($faceModels.Keys)
    if ($LASTEXITCODE -ne 0) { throw 'Entpacken der Gesichtsmodelle fehlgeschlagen.' }
    foreach ($name in $faceModels.Keys) {
        $file = Join-Path $faceDir $name
        if ((Get-Sha256 $file) -ne $faceModels[$name]) { Remove-Item $file -Force; throw "Prüfsumme von $name stimmt nicht." }
    }
    Remove-Item $zip -Force
    Write-Ok 'Gesichtsmodelle installiert'
}

# ---- LLM: Ollama ------------------------------------------------------------------------------
$provider = "$(Get-Setting $config $defaults 'llm.provider')"
$llmUrl = "$(Get-Setting $config $defaults 'llm.base-url')".TrimEnd('/')
if ($provider -ne 'ollama') {
    Write-Step "Sprachmodell: $provider"
    if (Test-HttpOk "$llmUrl/v1/models") { Write-Ok "LLM-Server unter $llmUrl erreichbar" }
    else { Write-Warn2 "LLM-Server unter $llmUrl nicht erreichbar - bitte selbst starten." }
} else {
    Write-Step 'Sprachmodell: Ollama'
    function Find-Ollama {
        $cmd = Get-Command ollama -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
        $default = Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'
        if (Test-Path $default) { return $default }
        return $null
    }
    $ollama = Find-Ollama
    if (-not (Test-HttpOk "$llmUrl/api/version")) {
        if (-not $ollama) {
            $asset = Get-GitHubAsset 'ollama/ollama' '^OllamaSetup\.exe$'
            $setup = Join-Path $downloads $asset.Name
            Save-CheckedDownload -Url $asset.Url -File $setup -Sha256 $asset.Sha256 -Size $asset.Size -What "Ollama $($asset.Tag)"
            Write-Info 'Installiere Ollama ...'
            $p = Start-Process $setup -ArgumentList '/VERYSILENT', '/NORESTART', '/SUPPRESSMSGBOXES' -Wait -PassThru
            if ($p.ExitCode -ne 0) { throw "Ollama-Installation fehlgeschlagen (Exit-Code $($p.ExitCode))." }
            Remove-Item $setup -Force
            $ollama = Find-Ollama
            if (-not $ollama) { throw 'Ollama wurde installiert, aber ollama.exe nicht gefunden.' }
            Write-Ok 'Ollama installiert'
        }
        Write-Info 'Starte Ollama ...'
        $app = Join-Path (Split-Path $ollama) 'ollama app.exe'
        if (Test-Path $app) { Start-Process $app | Out-Null } else { Start-Process $ollama -ArgumentList 'serve' -WindowStyle Hidden | Out-Null }
        $deadline = (Get-Date).AddSeconds(45)
        while (-not (Test-HttpOk "$llmUrl/api/version") -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
        if (-not (Test-HttpOk "$llmUrl/api/version")) { throw "Ollama antwortet nicht unter $llmUrl." }
    }
    $version = (Invoke-Json "$llmUrl/api/version").version
    Write-Ok "Ollama $version läuft"

    $installed = @((Invoke-Json "$llmUrl/api/tags").models | ForEach-Object { $_.name })

    # Prüft nur – es werden NIE Modelle heruntergeladen. Welches Modell verwendet wird, legst du in der App
    # fest (Einstellungen → Sprachmodell, Auswahl aus den installierten Modellen). Beim allerersten Start
    # wird ein schon vorhandenes Modell derselben Familie übernommen (z. B. qwen3.6:latest statt qwen3.6:35b-a3b).
    function Confirm-OllamaModel([string]$settingPath, [string]$what) {
        $name = "$(Get-Setting $config $defaults $settingPath)"
        $match = $installed | Where-Object { $_ -eq $name -or $_ -eq "${name}:latest" } | Select-Object -First 1
        if ($match) { Write-Ok "$what $name vorhanden"; return }
        $family = $name.Split(':')[0]
        $sameFamily = $installed | Where-Object { $_.Split(':')[0] -eq $family } | Select-Object -First 1
        if ($firstRun -and $sameFamily) {
            $section, $key = $settingPath.Split('.')
            if (-not $config.officecompanion.$section) {
                $config.officecompanion | Add-Member -NotePropertyName $section -NotePropertyValue ([pscustomobject]@{})
            }
            $config.officecompanion.$section | Add-Member -NotePropertyName $key -NotePropertyValue $sameFamily -Force
            Save-Config
            Write-Ok "$what ${sameFamily}: in Ollama vorhanden, in config.json übernommen"
            return
        }
        Write-Warn2 "$what '$name' ist in Ollama nicht installiert – es wird nichts heruntergeladen."
        Write-Info "Bitte in der App unter Einstellungen → Sprachmodell ein installiertes Modell wählen."
        if ($installed) { Write-Info "Installiert: $($installed -join ', ')" } else { Write-Info 'In Ollama ist noch kein Modell installiert.' }
    }
    Confirm-OllamaModel 'memory.embedding-model' 'Embedding-Modell'
}

Remove-Item $downloads -Recurse -Force -ErrorAction SilentlyContinue
Write-Host ''
Write-Host 'Einrichtung abgeschlossen.' -ForegroundColor Green
exit 0
