# Startet OfficeCompanion aus dem Repository (aufgerufen von start.bat):
#   1. Entwicklungswerkzeuge prüfen: JDK 21, Node.js (fehlen sie, werden sie portabel nach runtime\tools geladen)
#   2. Abhängigkeiten installieren und bauen, falls sich etwas geändert hat
#   3. Die App starten. Sie führt die Einrichtung aus (scripts\setup.ps1: Werkzeuge und Modelle
#      prüfen/laden, mit Fortschritt im Fenster), startet dann das Backend, das Backend whisper-server
#      und Piper. Nach Änderungen in den Einstellungen wiederholt die App das.
#   -Demo: Demo-Modus – eine simulierte Besucherin statt Kamera und Mikrofon (eigene, leere Datenbank).
param([switch]$SkipSetup, [switch]$Demo)
. (Join-Path $PSScriptRoot 'lib.ps1')
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }
Initialize-Proxy

$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root 'runtime'
$tools = Join-Path $runtime 'tools'
$backendDir = Join-Path $root 'backend'
$frontendDir = Join-Path $root 'frontend'
New-Item -ItemType Directory -Force $tools | Out-Null

# ---- 1. JDK 21 --------------------------------------------------------------------------------
Write-Step 'Java (JDK 21)'
function Get-JavaMajor([string]$java) {
    try {
        $out = cmd /c "`"$java`" -version 2>&1"
        if ("$out" -match 'version "(\d+)') { return [int]$Matches[1] }
    } catch { }
    return 0
}
$portableJdk = Join-Path $tools 'jdk'
$javaExe = $null
foreach ($candidate in @(
        $(if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' }),
        $((Get-Command java -ErrorAction SilentlyContinue).Source),
        (Join-Path $portableJdk 'bin\java.exe'))) {
    if ($candidate -and (Test-Path $candidate) -and (Get-JavaMajor $candidate) -ge 21) {
        if (-not (Test-JdkVcRuntime $candidate)) {
            Write-Warn2 "Skipping $(Split-Path (Split-Path $candidate)): its C++ runtime (msvcp140.dll $(Get-JdkVcRuntimeVersion $candidate)) is too old for face recognition (needs 14.40+)."
            continue
        }
        $javaExe = $candidate; break
    }
}
if (-not $javaExe) {
    $zip = Join-Path $tools 'jdk21.zip'
    $sha = ((Invoke-WebRequest 'https://aka.ms/download-jdk/microsoft-jdk-21-windows-x64.zip.sha256sum.txt' -UseBasicParsing).Content -split '\s+')[0]
    Save-CheckedDownload -Url 'https://aka.ms/download-jdk/microsoft-jdk-21-windows-x64.zip' -File $zip -Sha256 $sha -What 'Microsoft OpenJDK 21'
    $tmp = Join-Path $tools 'jdk-extract'
    Expand-ZipTo $zip $tmp
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    if (Test-Path $portableJdk) { Remove-Item $portableJdk -Recurse -Force }
    Move-Item $inner.FullName $portableJdk
    Remove-Item $tmp, $zip -Recurse -Force
    $javaExe = Join-Path $portableJdk 'bin\java.exe'
}
$env:JAVA_HOME = Split-Path (Split-Path $javaExe)
$env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path"
Write-Ok "Java $(Get-JavaMajor $javaExe): $env:JAVA_HOME"

# ---- 1b. Node.js ------------------------------------------------------------------------------
Write-Step 'Node.js'
$portableNode = Join-Path $tools 'node'
$nodeExe = $null
foreach ($candidate in @($((Get-Command node -ErrorAction SilentlyContinue).Source), (Join-Path $portableNode 'node.exe'))) {
    if ($candidate -and (Test-Path $candidate)) {
        $v = & $candidate -v
        if ($v -match '^v(\d+)' -and [int]$Matches[1] -ge 20) { $nodeExe = $candidate; break }
    }
}
if (-not $nodeExe) {
    $sums = (Invoke-WebRequest 'https://nodejs.org/dist/latest-v24.x/SHASUMS256.txt' -UseBasicParsing).Content
    $line = ($sums -split "`n") | Where-Object { $_ -match 'node-v[\d.]+-win-x64\.zip$' } | Select-Object -First 1
    $sha, $name = $line.Trim() -split '\s+'
    $zip = Join-Path $tools $name
    Save-CheckedDownload -Url "https://nodejs.org/dist/latest-v24.x/$name" -File $zip -Sha256 $sha -What "Node.js ($name)"
    $tmp = Join-Path $tools 'node-extract'
    Expand-ZipTo $zip $tmp
    if (Test-Path $portableNode) { Remove-Item $portableNode -Recurse -Force }
    Move-Item (Get-ChildItem $tmp -Directory | Select-Object -First 1).FullName $portableNode
    Remove-Item $tmp, $zip -Recurse -Force
    $nodeExe = Join-Path $portableNode 'node.exe'
}
$env:Path = "$(Split-Path $nodeExe);$env:Path"
Write-Ok "Node.js $(& $nodeExe -v)"

# ---- 2. Abhängigkeiten und Build ----------------------------------------------------------------
function Get-NewestWrite([string[]]$paths) {
    $newest = [datetime]::MinValue
    foreach ($p in $paths) {
        if (-not (Test-Path $p)) { continue }
        $item = Get-Item $p
        $files = if ($item.PSIsContainer) { Get-ChildItem $p -Recurse -File } else { @($item) }
        foreach ($f in $files) { if ($f.LastWriteTimeUtc -gt $newest) { $newest = $f.LastWriteTimeUtc } }
    }
    return $newest
}

Write-Step 'Frontend: dependencies'
$lockStamp = Join-Path $frontendDir 'node_modules\.package-lock.json'
$electron = Join-Path $frontendDir 'node_modules\electron\dist\electron.exe'
if (-not (Test-Path $lockStamp) -or -not (Test-Path $electron) -or (Get-Item (Join-Path $frontendDir 'package.json')).LastWriteTimeUtc -gt (Get-Item $lockStamp).LastWriteTimeUtc) {
    Push-Location $frontendDir
    try {
        cmd /c 'npm install --no-audit --no-fund 2>&1' | Write-Host
        if ($LASTEXITCODE -ne 0) { throw 'npm install failed. Behind a proxy: see README, section "Proxy".' }
    } finally { Pop-Location }
    Write-Ok 'installed'
} else {
    Write-Ok 'up to date'
}

Write-Step 'Building backend'
[xml]$pom = Get-Content (Join-Path $backendDir 'pom.xml')
$jar = Join-Path $backendDir "target\officecompanion-backend-$($pom.project.version).jar"
$srcNewest = Get-NewestWrite @((Join-Path $backendDir 'src\main'), (Join-Path $backendDir 'pom.xml'))
if (-not (Test-Path $jar) -or $srcNewest -gt (Get-Item $jar).LastWriteTimeUtc) {
    Push-Location $backendDir
    try {
        $mavenExitCode = Invoke-Maven -BackendDir $backendDir -Arguments @('-q', '-B', '-ntp', '-DskipTests', 'package')
        if ($mavenExitCode -ne 0) { throw 'Backend build failed (Maven package).' }
    } finally { Pop-Location }
    Write-Ok "built: $(Split-Path $jar -Leaf)"
} else {
    Write-Ok 'up to date'
}

Write-Step 'Building frontend'
$outIndex = Join-Path $frontendDir 'out\renderer\index.html'
$feNewest = Get-NewestWrite @((Join-Path $frontendDir 'src'), (Join-Path $frontendDir 'electron.vite.config.ts'), (Join-Path $frontendDir 'package.json'))
if (-not (Test-Path $outIndex) -or $feNewest -gt (Get-Item $outIndex).LastWriteTimeUtc) {
    Push-Location $frontendDir
    try {
        cmd /c 'npm run build 2>&1' | Write-Host
        if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed (npm run build).' }
    } finally { Pop-Location }
    Write-Ok 'built'
} else {
    Write-Ok 'up to date'
}

# ---- 3. Starten (die App führt die Einrichtung im Fenster aus) ------------------------------------
& (Join-Path $PSScriptRoot 'stop.ps1') -HomeDir $runtime
$env:OC_RUN_SETUP = if ($SkipSetup) { '0' } else { '1' }
Write-Step 'Starting OfficeCompanion'
if (-not (Test-Path $electron)) { throw "Electron is missing ($electron) - run npm install in the frontend folder." }
$env:OC_HOME = $runtime
$env:OC_BACKEND_JAR = $jar
$env:OC_JAVA = $javaExe
if ($Demo) {
    $env:OC_DEMO = '1'
    Write-Ok 'Demo mode: a simulated visitor instead of camera and microphone (separate, empty database).'
} else {
    Remove-Item Env:\OC_DEMO -ErrorAction SilentlyContinue
}
# Nur Entwicklungsrechner: Google Gemini statt Ollama, wenn in der .env ein Key steht (siehe .env.example)
Enable-GeminiFromDotEnv $root | Out-Null
# VS-Code-Terminals setzen ELECTRON_RUN_AS_NODE – dann öffnet electron.exe kein Fenster.
Remove-Item Env:\ELECTRON_RUN_AS_NODE -ErrorAction SilentlyContinue
Start-Process -FilePath $electron -ArgumentList '.' -WorkingDirectory $frontendDir | Out-Null
Write-Ok 'The app starts in its own window. You can close this window.'
