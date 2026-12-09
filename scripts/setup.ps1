# Prüft alles, was OfficeCompanion zur Laufzeit braucht, und lädt Fehlendes herunter:
#
#   tools\whisper\        whisper.cpp-Server (CUDA-Build bei NVIDIA-GPU, sonst CPU)
#   tools\whisper-cpu\    CPU-Build als Rückfall (nur im Installer enthalten)
#   tools\uv\, tools\python\, tools\piper-venv\   Piper-TTS (eigene Python-Umgebung über uv)
#   models\whisper\       Whisper-Modell (Standard: large-v3-turbo)
#   models\piper\         Piper-Stimme (Standard: en_US-lessac-high)
#   models\face\          Gesichtsmodelle SCRFD + ArcFace
#   Ollama                wird nur geprüft (und installiert, falls es fehlt) – Sprachmodelle werden NIE geladen
#   config.json           Konfiguration (wird beim ersten Mal aus config\default-config.json angelegt)
#
# Ist alles da (z. B. weil der Installer es mitgebracht hat), ist das Skript in Sekunden durch.
# Es wird von start.bat (Entwicklung) und von der installierten App bei jedem Start aufgerufen.
# Downloads gehen über den Proxy aus HTTPS_PROXY oder den Windows-Einstellungen (mit Windows-Anmeldung).
#
# Ausgaben sind Englisch (die App zeigt sie im Startbildschirm an).
param(
    # Datenordner. Standard: <repo>\runtime
    [string]$HomeDir = '',
    # Wird von der installierten App übergeben (keine Entwicklungs-Schritte).
    [switch]$NoBuild,
    # Für deployment\build.ps1: Bundle für den Installer füllen (CUDA-Build + CPU-Rückfall, kein Selbsttest,
    # kein Ollama).
    [switch]$Bundle
)
. (Join-Path $PSScriptRoot 'lib.ps1')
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
$FallbackPythonVersion = '3.11'
$supportedPythonVersions = if ($Bundle) { @($PythonVersion) } else { @($PythonVersion, $FallbackPythonVersion) }
$explicitHttpProxy = $env:HTTP_PROXY
$explicitHttpsProxy = $env:HTTPS_PROXY

Write-Host "OfficeCompanion setup (data folder: $HomeDir)"
Initialize-Proxy

# ---- Configuration -------------------------------------------------------------------------------
Write-Step 'Configuration'
$defaultsFile = Join-Path $root 'config\default-config.json'
$configFile = Join-Path $HomeDir 'config.json'
$defaults = Get-Content $defaultsFile -Raw -Encoding UTF8 | ConvertFrom-Json
$firstRun = -not (Test-Path $configFile)
if ($Bundle) {
    $config = $defaults   # das Bundle enthält immer die Standardmodelle
} else {
    if ($firstRun) {
        Copy-Item $defaultsFile $configFile
        Write-Ok "config.json created: $configFile"
    } else {
        Write-Ok 'config.json present'
    }
    $config = Get-Content $configFile -Raw -Encoding UTF8 | ConvertFrom-Json
}

function Save-Config {
    $json = $config | ConvertTo-Json -Depth 10
    [IO.File]::WriteAllText($configFile, $json, (New-Object Text.UTF8Encoding($false)))
}

# ---- Visual C++ runtime (for whisper.cpp) --------------------------------------------------------
if (-not $Bundle) {
    Write-Step 'Visual C++ runtime'
    $sys = Join-Path $env:SystemRoot 'System32'
    if ((Test-Path (Join-Path $sys 'vcruntime140.dll')) -and (Test-Path (Join-Path $sys 'msvcp140.dll')) -and
            (Test-Path (Join-Path $sys 'vcruntime140_1.dll'))) {
        Write-Ok 'present'
    } else {
        $vc = Join-Path $downloads 'vc_redist.x64.exe'
        Save-CheckedDownload -Url 'https://aka.ms/vs/17/release/vc_redist.x64.exe' -File $vc -What 'Visual C++ Redistributable'
        Write-Info 'Installing (Windows asks for administrator rights) ...'
        $p = Start-Process $vc -ArgumentList '/install', '/quiet', '/norestart' -Verb RunAs -Wait -PassThru
        if ($p.ExitCode -notin 0, 1638, 3010) { throw "Visual C++ Redistributable: installation failed (exit code $($p.ExitCode))." }
        Write-Ok 'installed'
    }
}

# ---- whisper.cpp ---------------------------------------------------------------------------------
Write-Step 'Speech recognition: whisper.cpp'
$whisperDir = Join-Path $tools 'whisper'
$whisperCpuDir = Join-Path $tools 'whisper-cpu'
$whisperExe = Join-Path $whisperDir 'whisper-server.exe'
$variantFile = Join-Path $whisperDir '.variant'
$wantedVariant = "$(Get-Setting $config $defaults 'setup.whisper-variant')"
if ($Bundle) { $wantedVariant = 'cuda' }
if ($wantedVariant -notin 'cuda', 'cpu') { $wantedVariant = if (Test-NvidiaGpu) { 'cuda' } else { 'cpu' } }
$haveVariant = if (Test-Path $variantFile) { (Get-Content $variantFile -Raw).Trim() } else { '' }
# Fiel der CUDA-Build beim Selbsttest durch, bleibt es bei CPU (Marker .cuda-failed).
if ($wantedVariant -eq 'cuda' -and (Test-Path (Join-Path $whisperDir '.cuda-failed'))) { $wantedVariant = 'cpu' }

# Lädt einen whisper.cpp-Build nach $target (oder kopiert den mitgelieferten CPU-Build).
function Install-Whisper([string]$variant, [string]$target) {
    if ($variant -eq 'cpu' -and $target -eq $whisperDir -and (Test-Path (Join-Path $whisperCpuDir 'whisper-server.exe'))) {
        if (Test-Path $whisperDir) { Remove-Item $whisperDir -Recurse -Force }
        Copy-Item $whisperCpuDir $whisperDir -Recurse
        Set-Content (Join-Path $whisperDir '.variant') 'cpu' -Encoding ASCII
        Write-Ok 'whisper.cpp (cpu) installed from the bundled copy'
        return
    }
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
    if (-not $server) { throw "whisper-server.exe not found in $($asset.Name)." }
    if (Test-Path $target) { Remove-Item $target -Recurse -Force }
    New-Item -ItemType Directory -Force $target | Out-Null
    Copy-Item (Join-Path $server.DirectoryName '*') $target -Recurse -Force
    Remove-Item $tmp -Recurse -Force
    Set-Content (Join-Path $target '.variant') $variant -Encoding ASCII
    Remove-Item $zip -Force   # Archiv wird nicht mehr gebraucht (der CUDA-Build ist ~700 MB)
    Write-Ok "whisper.cpp $($asset.Tag) ($variant) installed"
}

if ((Test-Path $whisperExe) -and $haveVariant -eq $wantedVariant) {
    Write-Ok "whisper-server present ($haveVariant)"
} else {
    Install-Whisper $wantedVariant $whisperDir
}
if ($Bundle -and -not (Test-Path (Join-Path $whisperCpuDir 'whisper-server.exe'))) {
    Install-Whisper 'cpu' $whisperCpuDir   # Rückfall, falls CUDA auf dem Zielrechner nicht läuft
}

# ---- Whisper model -------------------------------------------------------------------------------
$whisperModel = "$(Get-Setting $config $defaults 'stt.model-file')"
$whisperModelFile = Join-Path $models "whisper\$whisperModel"
if (Test-Path $whisperModelFile) {
    Write-Ok "Whisper model $whisperModel present"
} else {
    $file = Get-HfFile 'ggerganov/whisper.cpp' $whisperModel
    Save-CheckedDownload -Url $file.Url -File $whisperModelFile -Sha256 $file.Sha256 -Size $file.Size -What "Whisper model $whisperModel"
}

# Selbsttest: Läuft der Build auf dieser GPU? (Bei neuen GPUs wie der RTX 50er-Serie muss CUDA die
# Kernel beim ersten Mal übersetzen; schlägt das fehl, wird auf den CPU-Build gewechselt.)
$testedFile = Join-Path $whisperDir '.selftest-ok'
if (-not $Bundle -and -not (Test-Path $testedFile)) {
    Write-Info 'Testing speech recognition (the first time this can take a minute) ...'
    $wav = Join-Path $downloads 'selftest.wav'
    $samples = 16000
    $bytes = New-Object byte[] (44 + $samples * 2)
    $w = New-Object IO.BinaryWriter([IO.MemoryStream]::new($bytes))
    $w.Write([Text.Encoding]::ASCII.GetBytes('RIFF')); $w.Write([int](36 + $samples * 2)); $w.Write([Text.Encoding]::ASCII.GetBytes('WAVEfmt '))
    $w.Write([int]16); $w.Write([int16]1); $w.Write([int16]1); $w.Write([int]16000); $w.Write([int]32000); $w.Write([int16]2); $w.Write([int16]16)
    $w.Write([Text.Encoding]::ASCII.GetBytes('data')); $w.Write([int]($samples * 2)); $w.Flush()
    [IO.File]::WriteAllBytes($wav, $bytes)
    $cli = Join-Path $whisperDir 'whisper-cli.exe'
    $p = Start-Process $cli -ArgumentList '-m', "`"$whisperModelFile`"", '-f', "`"$wav`"", '-l', 'en', '-np' `
        -NoNewWindow -Wait -PassThru -RedirectStandardOutput (Join-Path $downloads 'selftest.out') -RedirectStandardError (Join-Path $downloads 'selftest.err')
    if ($p.ExitCode -eq 0) {
        Set-Content $testedFile 'ok' -Encoding ASCII
        Write-Ok 'Speech recognition works'
    } elseif ((Get-Content $variantFile -Raw).Trim() -eq 'cuda') {
        Write-Warn2 "The CUDA build does not run on this GPU (exit code $($p.ExitCode)) - switching to the CPU build."
        Get-Content (Join-Path $downloads 'selftest.err') -Tail 5 | ForEach-Object { Write-Info $_ }
        Install-Whisper 'cpu' $whisperDir
        Set-Content (Join-Path $whisperDir '.cuda-failed') 'x' -Encoding ASCII
        Set-Content $testedFile 'ok' -Encoding ASCII
    } else {
        Get-Content (Join-Path $downloads 'selftest.err') -Tail 10 | ForEach-Object { Write-Info $_ }
        throw "whisper.cpp does not start (exit code $($p.ExitCode))."
    }
    Remove-Item $wav, (Join-Path $downloads 'selftest.out'), (Join-Path $downloads 'selftest.err') -ErrorAction SilentlyContinue
}

# ---- Piper (speech output) -----------------------------------------------------------------------
Write-Step 'Speech output: Piper'
$uvDir = Join-Path $tools 'uv'
$uv = Join-Path $uvDir 'uv.exe'
$venv = Join-Path $tools 'piper-venv'
$venvPython = Join-Path $venv 'Scripts\python.exe'
$piperMarker = Join-Path $venv '.piper-version'
$pythonHome = Join-Path $tools 'python'

# Die Python-Umgebung verweist absolut auf ihr Python (pyvenv.cfg). Kommt sie aus dem Installer, liegt
# Python an einem anderen Ort als beim Bauen – dann den Verweis korrigieren.
$pyvenvCfg = Join-Path $venv 'pyvenv.cfg'
if (Test-Path $pyvenvCfg) {
    $cfgText = Get-Content $pyvenvCfg -Raw
    $homeLine = [regex]::Match($cfgText, '(?m)^home\s*=\s*(.+)$')
    if ($homeLine.Success -and -not (Test-Path (Join-Path $homeLine.Groups[1].Value.Trim() 'python.exe'))) {
        $python = Get-ChildItem $pythonHome -Recurse -Filter 'python.exe' -ErrorAction SilentlyContinue |
            Where-Object { $_.DirectoryName -notmatch 'Scripts|Lib' } | Select-Object -First 1
        if ($python) {
            $cfgText = [regex]::Replace($cfgText, '(?m)^home\s*=.*$', "home = $($python.DirectoryName)")
            [IO.File]::WriteAllText($pyvenvCfg, $cfgText, (New-Object Text.UTF8Encoding($false)))
            Write-Ok 'Python environment linked to this folder'
        }
    }
}

$pythonVersionOutput = $null
$pythonExitCode = 1
if (Test-Path $venvPython) {
    $previousErrorActionPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $pythonVersionOutput = & $venvPython -c 'import sys; print("%d.%d" % sys.version_info[:2])' 2>$null
        $pythonExitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previousErrorActionPreference
    }
}
$piperPythonOk = ($pythonExitCode -eq 0) -and ("$pythonVersionOutput".Trim() -in $supportedPythonVersions)
$piperOk = $piperPythonOk -and (Test-Path $piperMarker) -and ((Get-Content $piperMarker -Raw).Trim() -eq $PiperVersion)
if ((Test-Path $venvPython) -and -not $piperPythonOk) {
    Write-Warn2 'Piper Python environment is broken; rebuilding it.'
}
if ($piperOk) {
    Write-Ok "Piper $PiperVersion present"
} else {
    $systemPython = $null
    $systemPythonVersion = $null
    $launcher = Get-Command py.exe -ErrorAction SilentlyContinue
    if ($launcher) {
        foreach ($candidateVersion in $supportedPythonVersions) {
            $previousErrorActionPreference = $ErrorActionPreference
            try {
                $ErrorActionPreference = 'Continue'
                $candidate = & $launcher.Source "-$candidateVersion" -c 'import sys; print(sys.executable)' 2>$null
                $launcherExitCode = $LASTEXITCODE
            } finally {
                $ErrorActionPreference = $previousErrorActionPreference
            }
            if ($launcherExitCode -eq 0 -and $candidate -and (Test-Path "$candidate")) {
                $systemPython = "$candidate".Trim()
                $systemPythonVersion = $candidateVersion
                break
            }
        }
        if (-not $systemPython) {
            Write-Info "The Python launcher did not find a supported version ($($supportedPythonVersions -join ', ')); checking other options."
        }
    }
    if (-not $systemPython) {
        $pythonCommand = Get-Command python.exe -ErrorAction SilentlyContinue
        if ($pythonCommand) {
            $versionOutput = & $pythonCommand.Source --version 2>&1
            if ($versionOutput -match '^Python (\d+\.\d+)(\.\d+)?$' -and $supportedPythonVersions -contains $Matches[1]) {
                $systemPython = $pythonCommand.Source
                $systemPythonVersion = $Matches[1]
            }
        }
    }
    if (-not (Test-Path $uv)) {
        $asset = Get-GitHubAsset 'astral-sh/uv' '^uv-x86_64-pc-windows-msvc\.zip$'
        $zip = Join-Path $downloads $asset.Name
        Save-CheckedDownload -Url $asset.Url -File $zip -Sha256 $asset.Sha256 -Size $asset.Size -What "uv $($asset.Tag)"
        Expand-ZipTo $zip $uvDir
        Remove-Item $zip -Force
    }
    $env:UV_PYTHON_INSTALL_DIR = $pythonHome
    $env:UV_CACHE_DIR = Join-Path $tools 'uv-cache'
    $pipConfigFile = Join-Path $env:APPDATA 'pip\pip.ini'
    if (Test-Path $pipConfigFile) {
        $pipConfigText = Get-Content $pipConfigFile -Raw
        $proxyMatch = [regex]::Match($pipConfigText, '(?im)^\s*proxy\s*=\s*(\S+)')
        if ($proxyMatch.Success) {
            $pipProxy = $proxyMatch.Groups[1].Value
            if (-not $explicitHttpProxy) { $env:HTTP_PROXY = $pipProxy }
            if (-not $explicitHttpsProxy) { $env:HTTPS_PROXY = $pipProxy }
            $proxyUri = [Uri]$pipProxy
            Write-Info "Using Python package proxy from pip.ini: $($proxyUri.Host):$($proxyUri.Port)"
        }
        $indexMatch = [regex]::Match($pipConfigText, '(?im)^\s*index-url\s*=\s*(\S+)')
        if ($indexMatch.Success) {
            $indexUrl = $indexMatch.Groups[1].Value
            $indexUri = [Uri]$indexUrl
            $env:UV_INDEX_URL = $indexUrl
            $env:UV_SYSTEM_CERTS = 'true'
            $noProxyHosts = @($env:NO_PROXY -split ',') + @($env:no_proxy -split ',') + @($indexUri.Host)
            $env:NO_PROXY = ($noProxyHosts | Where-Object { $_ } | Select-Object -Unique) -join ','
            $env:no_proxy = $env:NO_PROXY
            Write-Info "Using Python package index from pip.ini: $($indexUri.Host)"
        }
    }
    if ($systemPython) {
        $selectedPythonVersion = $systemPythonVersion
        if ($Bundle) {
            $portablePythonHome = Join-Path $pythonHome 'system'
            if (Test-Path $portablePythonHome) { Remove-Item $portablePythonHome -Recurse -Force }
            $systemPythonHome = Split-Path $systemPython
            Write-Info "Bundling installed Python $systemPythonVersion from $systemPython ..."
            $portableDlls = Join-Path $portablePythonHome 'DLLs'
            $portableLib = Join-Path $portablePythonHome 'Lib'
            New-Item -ItemType Directory -Force $portableDlls, $portableLib | Out-Null
            Get-ChildItem $systemPythonHome -File -Force | Copy-Item -Destination $portablePythonHome -Force
            Get-ChildItem (Join-Path $systemPythonHome 'DLLs') -Force |
                Copy-Item -Destination $portableDlls -Recurse -Force
            Get-ChildItem (Join-Path $systemPythonHome 'Lib') -Force |
                Where-Object { $_.Name -ne 'site-packages' } |
                Copy-Item -Destination $portableLib -Recurse -Force
            $pythonSource = Join-Path $portablePythonHome (Split-Path $systemPython -Leaf)
        } else {
            $pythonSource = $systemPython
            Write-Info "Using installed Python $systemPythonVersion`: $systemPython"
        }
        $env:UV_PYTHON_PREFERENCE = 'only-system'
    } else {
        $pythonSource = $PythonVersion
        $selectedPythonVersion = $PythonVersion
        $env:UV_PYTHON_PREFERENCE = 'only-managed'
    }
    if (Test-Path $venv) { Remove-Item $venv -Recurse -Force }
    Write-Info "Creating Python environment (Python $selectedPythonVersion) ..."
    & $uv venv $venv --python $pythonSource --quiet
    if ($LASTEXITCODE -ne 0) { throw 'uv venv failed.' }
    Write-Info "Installing piper-tts $PiperVersion ..."
    & $uv pip install --python $venvPython --quiet "piper-tts[http]==$PiperVersion"
    if ($LASTEXITCODE -ne 0) { throw 'Installing piper-tts failed.' }
    Set-Content $piperMarker $PiperVersion -Encoding ASCII
    Remove-Item (Join-Path $tools 'uv-cache') -Recurse -Force -ErrorAction SilentlyContinue
    Write-Ok "Piper $PiperVersion installed"
}

$voice = "$(Get-Setting $config $defaults 'tts.piper.voice')"
$voiceFile = Join-Path $models "piper\$voice.onnx"
if ((Test-Path $voiceFile) -and (Test-Path "$voiceFile.json")) {
    Write-Ok "Voice $voice present"
} else {
    # Name wie en_US-lessac-high  ->  en/en_US/lessac/high/en_US-lessac-high.onnx
    if ($voice -notmatch '^(([a-z]{2,3})_[A-Z]{2})-(.+)-(x_low|low|medium|high)$') { throw "Invalid voice name: $voice" }
    $voicePath = "$($Matches[2])/$($Matches[1])/$($Matches[3])/$($Matches[4])/$voice"
    $onnx = Get-HfFile 'rhasspy/piper-voices' "$voicePath.onnx"
    $json = Get-HfFile 'rhasspy/piper-voices' "$voicePath.onnx.json"
    Save-CheckedDownload -Url $onnx.Url -File $voiceFile -Sha256 $onnx.Sha256 -Size $onnx.Size -What "Voice $voice"
    Save-CheckedDownload -Url $json.Url -File "$voiceFile.json" -What "Voice $voice (configuration)"
}

# ---- Face recognition: SCRFD + ArcFace (InsightFace buffalo_l) ------------------------------------
Write-Step 'Face recognition: SCRFD + ArcFace'
$faceDir = Join-Path $models 'face'
# Aus dem Archiv werden nur Detektor und Merkmalsmodell gebraucht (keine Alters-/Geschlechtsschätzung).
$faceModels = [ordered]@{
    'det_10g.onnx'   = '5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91'
    'w600k_r50.onnx' = '4c06341c33c2ca1f86781dab0e829f88ad5b64be9fba56e56bc9ebdefc619e43'
}
$missing = @($faceModels.Keys | Where-Object { -not (Test-Path (Join-Path $faceDir $_)) })
if (-not $missing) {
    Write-Ok 'Face models present'
} else {
    $zip = Join-Path $downloads 'buffalo_l.zip'
    Save-CheckedDownload -Url 'https://github.com/deepinsight/insightface/releases/download/v0.7/buffalo_l.zip' -File $zip `
        -Sha256 '80ffe37d8a5940d59a7384c201a2a38d4741f2f3c51eef46ebb28218a7b0ca2f' -Size 288621354 -What 'InsightFace buffalo_l'
    New-Item -ItemType Directory -Force $faceDir | Out-Null
    $tar = Join-Path $env:SystemRoot 'System32\tar.exe'
    & $tar -xf $zip -C $faceDir @($faceModels.Keys)
    if ($LASTEXITCODE -ne 0) { throw 'Extracting the face models failed.' }
    foreach ($name in $faceModels.Keys) {
        $file = Join-Path $faceDir $name
        if ((Get-Sha256 $file) -ne $faceModels[$name]) { Remove-Item $file -Force; throw "Checksum of $name does not match." }
    }
    Remove-Item $zip -Force
    Write-Ok 'Face models installed'
}
# Gesichtsnetz in der Anzeige: Google MediaPipe Face Mesh V2 als ONNX (Apache-2.0), 478 Punkte inkl. Stirn.
Remove-Item (Join-Path $faceDir '2d106det.onnx') -ErrorAction SilentlyContinue   # Vorgänger, nicht mehr gebraucht
Save-CheckedDownload -Url 'https://huggingface.co/fernandotonon/QtMeshEditor-facemesh-onnx/resolve/main/face_landmarks.onnx' `
    -File (Join-Path $faceDir 'face_landmarks.onnx') -Sha256 'd16e5a55e6a480284d468ee32469692464049518c311662ab3956681de31e3e9' `
    -Size 4920979 -What 'Face mesh model (MediaPipe)'

# ---- LLM: Ollama ---------------------------------------------------------------------------------
$provider = "$(Get-Setting $config $defaults 'llm.provider')"
$llmUrl = "$(Get-Setting $config $defaults 'llm.base-url')".TrimEnd('/')
if ($Bundle) {
    # Bundle: Ollama und Sprachmodelle gehören nicht hinein
} elseif ($env:OC_CLOUD_LLM -eq '1') {
    # Entwicklungsrechner mit Google-Key in der .env: kein Ollama nötig
    Write-Step "Language model: Google Gemini ($env:OFFICECOMPANION_LLM_MODEL, from .env - for testing only)"
} elseif (-not (Test-LocalUrl $llmUrl) -and -not (Test-HttpOk "$llmUrl/api/version") -and -not (Test-HttpOk "$llmUrl/v1/models")) {
    # Sprachmodell auf einem anderen Rechner, der gerade nicht antwortet: hier nichts installieren
    Write-Step "Language model on another computer: $llmUrl"
    Write-Warn2 "Not reachable. Is the computer switched on and does Ollama listen on the network (OLLAMA_HOST=0.0.0.0)? See README."
} elseif ($provider -ne 'ollama') {
    Write-Step "Language model: $provider"
    if (Test-HttpOk "$llmUrl/v1/models") { Write-Ok "LLM server reachable at $llmUrl" }
    else { Write-Warn2 "LLM server not reachable at $llmUrl - please start it yourself." }
} else {
    Write-Step 'Language model: Ollama'
    function Find-Ollama {
        $cmd = Get-Command ollama -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
        $default = Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'
        if (Test-Path $default) { return $default }
        return $null
    }
    $ollama = Find-Ollama
    if (-not (Test-LocalUrl $llmUrl)) {
        Write-Ok "Ollama runs on another computer: $llmUrl"   # dort nichts installieren oder starten
    } elseif (-not (Test-HttpOk "$llmUrl/api/version")) {
        if (-not $ollama) {
            $asset = Get-GitHubAsset 'ollama/ollama' '^OllamaSetup\.exe$'
            $setup = Join-Path $downloads $asset.Name
            Save-CheckedDownload -Url $asset.Url -File $setup -Sha256 $asset.Sha256 -Size $asset.Size -What "Ollama $($asset.Tag)"
            Write-Info 'Installing Ollama ...'
            $p = Start-Process $setup -ArgumentList '/VERYSILENT', '/NORESTART', '/SUPPRESSMSGBOXES' -Wait -PassThru
            if ($p.ExitCode -ne 0) { throw "Ollama installation failed (exit code $($p.ExitCode))." }
            Remove-Item $setup -Force
            $ollama = Find-Ollama
            if (-not $ollama) { throw 'Ollama was installed, but ollama.exe was not found.' }
            Write-Ok 'Ollama installed'
        }
        Write-Info 'Starting Ollama ...'
        $app = Join-Path (Split-Path $ollama) 'ollama app.exe'
        if (Test-Path $app) { Start-Process $app | Out-Null } else { Start-Process $ollama -ArgumentList 'serve' -WindowStyle Hidden | Out-Null }
        $deadline = (Get-Date).AddSeconds(45)
        while (-not (Test-HttpOk "$llmUrl/api/version") -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
        if (-not (Test-HttpOk "$llmUrl/api/version")) { throw "Ollama does not answer at $llmUrl." }
    }
    $version = (Invoke-Json "$llmUrl/api/version").version
    Write-Ok "Ollama $version is running"

    $installed = @((Invoke-Json "$llmUrl/api/tags").models | ForEach-Object { $_.name })

    # Prüft nur – es werden NIE Modelle heruntergeladen. Welches Modell verwendet wird, legst du in der App
    # fest (Settings → Language model, Auswahl aus den installierten Modellen). Beim allerersten Start wird
    # ein schon vorhandenes Modell derselben Familie übernommen (z. B. qwen3.6:latest statt qwen3.6:35b-a3b).
    function Confirm-OllamaModel([string]$settingPath, [string]$what) {
        $name = "$(Get-Setting $config $defaults $settingPath)"
        $match = $installed | Where-Object { $_ -eq $name -or $_ -eq "${name}:latest" } | Select-Object -First 1
        if ($match) { Write-Ok "$what $name present"; return }
        $family = $name.Split(':')[0]
        $sameFamily = $installed | Where-Object { $_.Split(':')[0] -eq $family } | Select-Object -First 1
        if ($firstRun -and $sameFamily) {
            $section, $key = $settingPath.Split('.')
            if (-not $config.officecompanion.$section) {
                $config.officecompanion | Add-Member -NotePropertyName $section -NotePropertyValue ([pscustomobject]@{})
            }
            $config.officecompanion.$section | Add-Member -NotePropertyName $key -NotePropertyValue $sameFamily -Force
            Save-Config
            Write-Ok "$what ${sameFamily}: installed in Ollama, taken over into config.json"
            return
        }
        Write-Warn2 "$what '$name' is not installed in Ollama - nothing is downloaded."
        Write-Info 'Please choose an installed model in the app under Settings -> Language model.'
        if ($installed) { Write-Info "Installed: $($installed -join ', ')" } else { Write-Info 'No model is installed in Ollama yet.' }
    }

    Confirm-OllamaModel 'llm.model' 'Language model'
    Confirm-OllamaModel 'memory.embedding-model' 'Embedding model'
}

Remove-Item $downloads -Recurse -Force -ErrorAction SilentlyContinue
Write-Host ''
Write-Host 'Setup complete.' -ForegroundColor Green
exit 0
