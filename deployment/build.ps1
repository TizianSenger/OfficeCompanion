# Baut OfficeCompanion als eigenständige App zum Installieren – ohne Java, Maven oder Node.js auf dem
# Zielrechner:
#
#   deployment\build\OfficeCompanion\                   die App (OfficeCompanion.exe, resources\...)
#   deployment\dist\OfficeCompanion-<version>-win-x64.zip  entpacken und starten
#   deployment\dist\OfficeCompanion-Setup-<version>.exe    Setup-Assistent (Inno Setup, installer\officecompanion.iss)
#
# Was NICHT im Setup steckt (zu groß, wird beim ersten Start geladen, mit Fortschrittsanzeige im Fenster):
# whisper.cpp, Whisper-Modell, Piper und Stimme, ggf. Ollama und dessen Modelle. Das erledigt
# resources\scripts\setup.ps1 – dasselbe Skript wie bei start.bat. Datenordner: %LOCALAPPDATA%\OfficeCompanion
#
# Braucht auf DIESEM Rechner: JDK 21 (mit jlink), Node.js; Inno Setup 6 wird bei Bedarf installiert.
# Aufruf über create-installer.bat. -RunTests: Backend-Tests vor dem Bauen ausführen.
# -NoBundle: schlankes Setup ohne Modelle (die App lädt sie dann beim ersten Start).
#
# Standard: Das Setup bringt Spracherkennung, Sprachausgabe und Gesichtsmodelle mit. Sie werden einmalig nach
# deployment\cache\bundle geladen (bleibt zwischen Builds erhalten) – mit scripts\setup.ps1 -Bundle.
param([switch]$RunTests, [switch]$NoBundle)
. (Join-Path (Split-Path -Parent $PSScriptRoot) 'scripts\lib.ps1')

$deploy = $PSScriptRoot
$root = Split-Path -Parent $deploy
$backendDir = Join-Path $root 'backend'
$frontendDir = Join-Path $root 'frontend'
$buildDir = Join-Path $deploy 'build'
$out = Join-Path $buildDir 'OfficeCompanion'
$dist = Join-Path $deploy 'dist'

# Java-Module für das Backend (Spring Boot Web/WebSocket, später SQLite/JDBC und ONNX Runtime).
$modules = @(
    'java.base', 'java.desktop', 'java.instrument', 'java.logging', 'java.management', 'java.naming',
    'java.net.http', 'java.prefs', 'java.scripting', 'java.security.jgss', 'java.security.sasl', 'java.sql',
    'java.transaction.xa', 'java.xml', 'jdk.charsets', 'jdk.crypto.cryptoki', 'jdk.crypto.ec', 'jdk.localedata',
    'jdk.management', 'jdk.net', 'jdk.unsupported', 'jdk.zipfs'
) -join ','

function Get-JavaMajor([string]$java) {
    try {
        $out = cmd /c "`"$java`" -version 2>&1"
        if ("$out" -match 'version "(\d+)') { return [int]$Matches[1] }
    } catch { }
    return 0
}

$javaCandidates = @(
    $(if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' }),
    $((Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source),
    (Join-Path $root 'runtime\tools\jdk\bin\java.exe')
) | Where-Object { $_ } | Select-Object -Unique
$javaExe = $null
foreach ($candidate in $javaCandidates) {
    if (-not (Test-Path $candidate) -or (Get-JavaMajor $candidate) -ne 21) { continue }
    $candidateHome = Split-Path (Split-Path $candidate)
    if (-not (Test-Path (Join-Path $candidateHome 'bin\jlink.exe'))) { continue }
    if (-not (Test-JdkVcRuntime $candidate)) {
        Write-Warn2 "Skipping $(Split-Path $candidateHome): its C++ runtime (msvcp140.dll $(Get-JdkVcRuntimeVersion $candidate)) is too old for face recognition (needs 14.40+)."
        continue
    }
    $javaExe = $candidate
    break
}
if (-not $javaExe) {
    throw 'No compatible JDK 21 found. Run start.bat once to install Microsoft OpenJDK 21 under runtime\tools\jdk, or set JAVA_HOME to a JDK 21 with jlink and Visual C++ runtime 14.40+.'
}
$env:JAVA_HOME = Split-Path (Split-Path $javaExe)
$env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path"

foreach ($cmd in 'java', 'npm') {
    if (-not (Get-Command $cmd -ErrorAction SilentlyContinue)) { throw "'$cmd' nicht gefunden - JDK 21 und Node.js installieren (oder einmal start.bat ausführen)." }
}

[xml]$pom = Get-Content (Join-Path $backendDir 'pom.xml')
$jarVersion = $pom.project.version
$version = $jarVersion -replace '-SNAPSHOT$', ''
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw "Version in pom.xml muss wie 1.2.3 aussehen, nicht '$jarVersion'." }
Write-Host "Baue OfficeCompanion $version"

# ---- 0. Aufräumen ---------------------------------------------------------------------------------
Write-Step '0/6 Ergebnisse früherer Läufe entfernen'
Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($buildDir, [StringComparison]::OrdinalIgnoreCase) } |
    Stop-Process -Force -ErrorAction SilentlyContinue
foreach ($folder in $buildDir, $dist) {
    for ($try = 1; (Test-Path $folder) -and $try -le 10; $try++) {
        try { Remove-Item $folder -Recurse -Force -ErrorAction Stop } catch { Start-Sleep -Seconds 2 }
    }
    if (Test-Path $folder) { throw "$folder lässt sich nicht löschen (noch geöffnet?)." }
}
New-Item -ItemType Directory -Force $out, $dist | Out-Null

# ---- 1. Backend -------------------------------------------------------------------------------------
Write-Step '1/6 Backend bauen'
Push-Location $backendDir
try {
    $mvnArgs = if ($RunTests) { 'clean package' } else { 'clean package -DskipTests' }
    $mavenArguments = @('-q', '-B', '-ntp') + $mvnArgs.Split(' ')
    $mavenExitCode = Invoke-Maven -BackendDir $backendDir -Arguments $mavenArguments
    if ($mavenExitCode -ne 0) { throw 'Backend-Build fehlgeschlagen.' }
} finally { Pop-Location }
$jar = Join-Path $backendDir "target\officecompanion-backend-$jarVersion.jar"
if (-not (Test-Path $jar)) { throw "$jar nicht gefunden." }
Write-Ok "$(Split-Path $jar -Leaf) ($(Format-Size (Get-Item $jar).Length))"

# ---- 2. Frontend --------------------------------------------------------------------------------------
Write-Step '2/6 Frontend bauen'
Push-Location $frontendDir
try {
    if (-not (Test-Path 'node_modules\electron\dist\electron.exe') -or -not (Test-Path 'node_modules\rcedit')) {
        cmd /c 'npm install --no-audit --no-fund 2>&1' | Write-Host
        if ($LASTEXITCODE -ne 0) { throw 'npm install fehlgeschlagen.' }
    }
    cmd /c 'npm run build 2>&1' | Write-Host
    if ($LASTEXITCODE -ne 0) { throw 'Frontend-Build fehlgeschlagen.' }
} finally { Pop-Location }
Write-Ok 'gebaut'

# ---- 3. Java-Laufzeit -------------------------------------------------------------------------------
Write-Step '3/6 Schlanke Java-Laufzeit (jlink)'
$javaHome = $env:JAVA_HOME
$jlink = Join-Path $javaHome 'bin\jlink.exe'
$jreTemp = Join-Path $buildDir 'jre'
& $jlink --add-modules $modules --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output $jreTemp
if ($LASTEXITCODE -ne 0) { throw 'jlink fehlgeschlagen.' }
Write-Ok 'Java-Laufzeit erstellt'

# ---- 4. Zusammenbauen ----------------------------------------------------------------------------------
Write-Step '4/6 App zusammenbauen'
$electronDist = Join-Path $frontendDir 'node_modules\electron\dist'
Copy-Item (Join-Path $electronDist '*') $out -Recurse -Force
Rename-Item (Join-Path $out 'electron.exe') 'OfficeCompanion.exe'
Remove-Item (Join-Path $out 'resources\default_app.asar') -Force -ErrorAction SilentlyContinue
Get-ChildItem (Join-Path $out 'locales') -Filter '*.pak' | Where-Object { $_.Name -notin 'de.pak', 'en-US.pak' } | Remove-Item -Force

# Programmsymbol: einfaches Icon, hier erzeugt (PNG in ICO).
Add-Type -AssemblyName System.Drawing
$icon = Join-Path $buildDir 'icon.ico'
$bmp = New-Object Drawing.Bitmap 256, 256
$g = [Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = 'AntiAlias'
$g.Clear([Drawing.Color]::Transparent)
$g.FillEllipse((New-Object Drawing.SolidBrush ([Drawing.Color]::FromArgb(16, 20, 24))), 8, 8, 240, 240)
$g.FillEllipse((New-Object Drawing.SolidBrush ([Drawing.Color]::FromArgb(78, 161, 255))), 48, 48, 160, 160)
$g.FillEllipse((New-Object Drawing.SolidBrush ([Drawing.Color]::FromArgb(16, 20, 24))), 92, 92, 72, 72)
$g.Dispose()
$png = New-Object IO.MemoryStream
$bmp.Save($png, [Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()
$pngBytes = $png.ToArray()
$ico = New-Object IO.MemoryStream
$w = New-Object IO.BinaryWriter $ico
$w.Write([int16]0); $w.Write([int16]1); $w.Write([int16]1)                 # Header: 1 Bild
$w.Write([byte]0); $w.Write([byte]0); $w.Write([byte]0); $w.Write([byte]0)  # 256x256, keine Palette
$w.Write([int16]1); $w.Write([int16]32); $w.Write([int]$pngBytes.Length); $w.Write([int]22)
$w.Write($pngBytes); $w.Flush()
[IO.File]::WriteAllBytes($icon, $ico.ToArray())

$rcedit = Join-Path $frontendDir 'node_modules\rcedit\bin\rcedit-x64.exe'
& $rcedit (Join-Path $out 'OfficeCompanion.exe') --set-icon $icon `
    --set-version-string ProductName 'OfficeCompanion' --set-version-string FileDescription 'OfficeCompanion' `
    --set-version-string OriginalFilename 'OfficeCompanion.exe' --set-file-version $version --set-product-version $version
if ($LASTEXITCODE -ne 0) { throw 'Programmsymbol setzen fehlgeschlagen.' }

$resources = Join-Path $out 'resources'
$appDir = Join-Path $resources 'app'
New-Item -ItemType Directory -Force $appDir | Out-Null
Copy-Item (Join-Path $frontendDir 'out') $appDir -Recurse
$packageJson = [ordered]@{ name = 'officecompanion'; productName = 'OfficeCompanion'; version = $version; main = 'out/main/index.js' }
($packageJson | ConvertTo-Json) | Set-Content (Join-Path $appDir 'package.json') -Encoding ASCII

New-Item -ItemType Directory -Force (Join-Path $resources 'backend'), (Join-Path $resources 'scripts'), (Join-Path $resources 'config') | Out-Null
Copy-Item $jar (Join-Path $resources 'backend\officecompanion.jar')
Move-Item $jreTemp (Join-Path $resources 'jre')
# Eigener Prozessname fürs Backend (Task-Manager; ein "taskkill /IM java.exe" trifft es nicht).
Copy-Item (Join-Path $resources 'jre\bin\java.exe') (Join-Path $resources 'jre\bin\officecompanion-backend.exe')
foreach ($s in 'setup.ps1', 'lib.ps1') { Copy-Item (Join-Path $root "scripts\$s") (Join-Path $resources 'scripts') }
Copy-Item (Join-Path $root 'config\default-config.json') (Join-Path $resources 'config')
Copy-Item $icon (Join-Path $out 'OfficeCompanion.ico')

$size = (Get-ChildItem $out -Recurse -File | Measure-Object Length -Sum).Sum
Write-Ok "App-Ordner: $out ($(Format-Size $size))"

# ---- 5. ZIP -------------------------------------------------------------------------------------------
Write-Step '5/6 ZIP'
$zip = Join-Path $dist "OfficeCompanion-$version-win-x64.zip"
& (Join-Path $env:SystemRoot 'System32\tar.exe') -a -c -f $zip -C $buildDir 'OfficeCompanion'
if ($LASTEXITCODE -ne 0) { throw 'ZIP erstellen fehlgeschlagen.' }
Write-Ok "$zip ($(Format-Size (Get-Item $zip).Length))"

# ---- 6a. Bundle: Werkzeuge und Modelle fürs Setup ---------------------------------------------------
$bundleArg = @()
if (-not $NoBundle) {
    Write-Step '6a/6 Tools and models for the setup (cached in deployment\cache\bundle)'
    $bundleHome = Join-Path $deploy 'cache\bundle'
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $root 'scripts\setup.ps1') -HomeDir $bundleHome -Bundle | Write-Host
    if ($LASTEXITCODE -ne 0) { throw 'Filling the bundle failed (scripts\setup.ps1 -Bundle).' }
    $bundleSize = (Get-ChildItem (Join-Path $bundleHome 'tools'), (Join-Path $bundleHome 'models') -Recurse -File | Measure-Object Length -Sum).Sum
    Write-Ok "Bundle: $(Format-Size $bundleSize)"
    $bundleArg = @("/DBundleDir=$bundleHome")
}

# ---- 6. Setup ---------------------------------------------------------------------------------------
Write-Step '6/6 Setup-Assistent (Inno Setup)'
function Find-Iscc {
    @($env:INNO_ISCC,
        (Join-Path $env:LOCALAPPDATA 'Programs\Inno Setup 6\ISCC.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6\ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 6\ISCC.exe')) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
}
$iscc = Find-Iscc
if (-not $iscc) {
    Write-Info 'Inno Setup 6 fehlt - installiere es (einmalig, nur für diesen Benutzer) ...'
    $innoVersion = '6.7.3'
    $innoSetup = Join-Path $env:TEMP "innosetup-$innoVersion.exe"
    Save-CheckedDownload -Url "https://github.com/jrsoftware/issrc/releases/download/is-$($innoVersion -replace '\.', '_')/innosetup-$innoVersion.exe" `
        -File $innoSetup -Sha256 '9c73c3bae7ed48d44112a0f48e66742c00090bdb5bef71d9d3c056c66e97b732' -What "Inno Setup $innoVersion"
    $p = Start-Process $innoSetup -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', '/SP-', '/CURRENTUSER' -Wait -PassThru
    if ($p.ExitCode -ne 0) { throw "Inno Setup ließ sich nicht installieren (Exit-Code $($p.ExitCode))." }
    $iscc = Find-Iscc
    if (-not $iscc) { throw 'ISCC.exe nach der Installation nicht gefunden - INNO_ISCC setzen.' }
}
& $iscc /Q "/DAppVersion=$version" "/DAppDir=$out" "/DOutputDir=$dist" "/DIconFile=$icon" @bundleArg (Join-Path $deploy 'installer\officecompanion.iss')
if ($LASTEXITCODE -ne 0) { throw 'Inno Setup konnte das Setup nicht bauen.' }
$setup = Join-Path $dist "OfficeCompanion-Setup-$version.exe"
$setupFiles = @(Get-ChildItem $dist -Filter "OfficeCompanion-Setup-$version*")
Write-Ok "$($setupFiles.Count) setup file(s), $(Format-Size ($setupFiles | Measure-Object Length -Sum).Sum)"

Write-Host ''
Write-Host 'Fertig:' -ForegroundColor Green
Write-Host "  $setup   - Setup-Assistent (ohne Administratorrechte)" -ForegroundColor Green
Write-Host "  $zip   - entpacken und OfficeCompanion.exe starten" -ForegroundColor Green
if ($NoBundle) { Write-Host '  Beim ersten Start lädt die App whisper.cpp, Piper und die Modelle (einige GB).' -ForegroundColor Green }
else { Write-Host '  Spracherkennung, Sprachausgabe und Gesichtsmodelle sind im Setup enthalten (alle Setup-Dateien zusammen weitergeben).' -ForegroundColor Green }
