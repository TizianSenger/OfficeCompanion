# OfficeCompanion

Ein lokaler KI-Assistent fürs Büro: Er sieht über die Webcam, hört über das Mikrofon und antwortet
per Sprache. Personen, die ausdrücklich eingewilligt haben, erkennt er wieder und kennt ihren Namen,
ihre Rolle und frühere Gespräche. Alles läuft auf diesem Rechner – nichts geht in die Cloud.

**Die App funktioniert ausschließlich auf Englisch** (Oberfläche, Spracherkennung, Sprachausgabe,
Sprachbefehle). Diese README ist für Entwickler auf Deutsch.

## Starten

```
start.bat
```

Beim ersten Mal wird alles geprüft und Fehlendes heruntergeladen (einmalig, einige GB; Fortschritt im
App-Fenster). Danach startet die App in Sekunden – im Vollbild und immer im Vordergrund (Kiosk-Modus).

| Was | Woher | Wohin |
|-----|-------|-------|
| JDK 21, Node.js (nur falls nicht installiert) | Microsoft / nodejs.org | `runtime\tools\` |
| whisper.cpp-Server (CUDA bei NVIDIA, sonst CPU) | GitHub ggml-org/whisper.cpp | `runtime\tools\whisper\` |
| Whisper-Modell large-v3-turbo | Hugging Face | `runtime\models\whisper\` |
| Piper (eigene Python-Umgebung über uv; nutzt Python 3.12, sonst 3.11, falls installiert) | GitHub astral-sh/uv, PyPI | `runtime\tools\` |
| Stimme en_US-lessac-high | Hugging Face rhasspy/piper-voices | `runtime\models\piper\` |
| Gesichtsmodelle SCRFD + ArcFace (InsightFace buffalo_l) | GitHub deepinsight/insightface | `runtime\models\face\` |
| Gesichtsnetz MediaPipe Face Mesh V2 (478 Punkte, Apache-2.0) | Hugging Face fernandotonon/QtMeshEditor-facemesh-onnx | `runtime\models\face\` |
| Ollama selbst (nur falls nicht installiert) | GitHub ollama | Ollama |

**JDK manuell installieren:** Falls der automatische Download wegen Netzwerk oder Proxy scheitert,
lade das [Microsoft Build of OpenJDK 21](https://learn.microsoft.com/en-us/java/openjdk/download#openjdk-21)
als **Windows x64 ZIP** herunter. Entpacke den enthaltenen JDK-Ordner nach
`runtime\tools\jdk`, sodass `runtime\tools\jdk\bin\java.exe` existiert. Benötigt wird eine
Visual-C++-Laufzeit ab Version 14.40; das Microsoft-JDK enthält eine passende Laufzeit.

Jeder Download wird gegen seine SHA-256-Prüfsumme geprüft. **Sprachmodelle werden nie automatisch
heruntergeladen:** Welches der in Ollama installierten Modelle verwendet wird, wählst du unter
Einstellungen → Sprachmodell (Liste der installierten Modelle). Beim ersten Start wird ein vorhandenes
Modell derselben Familie übernommen (z. B. `qwen3.6:…`); fehlt das Modell, zeigt die App einen Hinweis.

**Installer:** `create-installer.bat` baut `deployment\dist\OfficeCompanion-Setup-<version>.exe`
(ohne Administratorrechte, eigene Java-Laufzeit). **Spracherkennung (whisper.cpp + large-v3-turbo,
CUDA- und CPU-Build), Sprachausgabe (Piper + Stimme) und Gesichtsmodelle sind enthalten** – beim
ersten Start muss nichts aus dem Internet geladen werden (ideal hinter dem Firmen-Proxy). Das Bundle
bleibt als einzelne, mehrere GB große EXE. Inno Setup benötigt oberhalb von 4,2 GB eine Aufteilung in
zusätzliche `.bin`-Dateien. Die Modelle werden beim ersten Build einmal nach `deployment\cache\bundle`
geladen. Schlankes Setup ohne Modelle: `create-installer.bat -NoBundle`. Sprachmodelle (LLM) sind nie
enthalten. Daten liegen in `%LOCALAPPDATA%\OfficeCompanion`.

## Bedienung

| Sagen (Englisch) oder Taste | Was passiert |
|-----------------------------|--------------|
| einfach losreden | Gespräch; Antwort per Sprache, Untertitel und Verlauf |
| **„Get to know me“** (Taste unter dem Kamerabild) | Erklärung, was gespeichert wird → nur ein eindeutiges **„Yes“** zählt → Name (mit Rückfrage) → Rolle → Gesicht aus 5 Blickrichtungen (8 Aufnahmen). Jede andere Antwort, „Cancel“ oder Gehen bricht ab – dann wird nichts gespeichert. |
| **„What do you know about me?“** (Taste „My data“) | Liest alles Gespeicherte vor und zeigt es an; einzelne Erinnerungen lassen sich löschen |
| **„Forget me“** | Rückfrage, dann werden Profil, Gesichtsvektoren, Erinnerungen, Gespräche und Einwilligung gelöscht |
| „Remember that …“ | Das Modell speichert den Fakt (`merke_dir`); im Verlauf erscheint „Remembered: …“ |
| „What's the weather like?“, „Do I need an umbrella in Paris tomorrow?“ | Wetter-Werkzeug (`get_weather`, Open-Meteo): jetzt, heute und die nächsten zwei Tage; ohne Ortsangabe der Standardort aus den Einstellungen |
| **⏻** oben rechts | App beenden (mit Rückfrage) |

**Bühne:** Unter der KI erscheint automatisch eine grafische Aufbereitung zum Gespräch – ohne dass man
danach fragen muss. Beim Wetter eine Wetterkarte wie auf einem Smart Display (animiertes Symbol,
Temperatur, gefühlt, Wind, Luftfeuchte, Stundenverlauf, nächste Tage); bei Zahlen, Vergleichen und
Listen ein Diagramm (Säulen/Balken, Linien, Ring), eine Tabelle oder beides (Werkzeug `show_on_stage`).
Ältere Karten lassen sich durchblättern (‹ ›), mit ✕ schließen; am Gesprächsende wird die Bühne geleert.
Bilder sind im Kartenformat vorgesehen.

Bedient wird per Sprache – eine Tastatur ist nicht nötig. Der Verlauf zeigt die Antwort Wort für Wort,
während sie entsteht. Ohne Kamera läuft alles weiter per Sprache; sind mehrere Kameras angeschlossen,
lässt sich oben im Kamerabild eine auswählen (wird gemerkt; eine neu eingesteckte Kamera startet von selbst).

Gäste werden begrüßt und können ganz normal reden – über sie wird nichts gespeichert. Geht eine
Person aus dem Bild (6 s) oder ist 60 s Stille, endet das Gespräch; bei bekannten Personen wird es
vorher zusammengefasst und als Erinnerung gespeichert.

## Demo-Modus

```
start.bat -Demo
```

Zum Vorführen oder für ein Bildschirmvideo: Statt Kamera und Mikrofon spielt eine **simulierte Besucherin
(Alex)** ein Drehbuch durch. Webcam und Mikrofon bleiben aus. Das Kamerabild zeigt ein gezeichnetes
Gesichtsnetz (MediaPipe-Gesichtsmodell), kein echtes Gesicht. Über der KI steht, was gerade gezeigt wird.

| Szene | Was passiert |
|-------|--------------|
| 1 | Alex kommt ins Bild → Gesicht erkannt, Gast, Begrüßung |
| 2–3 | „What's the weather like today?“ → Wetterkarte; Vergleich von Einwohnerzahlen → Diagramm |
| 4–5 | „Get to know me“ → Einwilligung, Name, Rolle, Gesicht aus 5 Blickrichtungen (der Kopf dreht sich mit) |
| 6 | „Please remember …“ → Erinnerung gespeichert |
| 7–8 | Alex geht (Zusammenfassung wird gespeichert), kommt wieder und wird mit Namen begrüßt |
| 9 | „What do you know about me?“ → eigene Daten; „Forget me“ + „Yes“ → alles gelöscht |

Danach beginnt die Demo von vorn.

**Echt** sind Spracherkennung (Whisper), Sprachmodell, Werkzeuge (Wetter, Bühne, Gedächtnis),
Sprachausgabe (Piper), das Speichern, Wiedererkennen und Löschen in der Datenbank sowie die Anwesenheits-
und Gesprächslogik. Die Sätze der Besucherin erzeugt die Sprachausgabe; sie werden hörbar abgespielt
(etwas schneller und höher als der Assistent) und gehen dann wie eine Mikrofonaufnahme durch Whisper.
**Simuliert** sind nur das Kamerabild und der Gesichtsmerkmalsvektor: Statt eines Fotos liefert die
Simulation einen festen synthetischen Vektor.

Die Demo nutzt eine **eigene Datenbank** (`runtime\data-demo`), die bei jedem Start geleert wird. Echte
Personen und Erinnerungen werden nicht angefasst. Die Einstellungen (Sprachmodell usw.) sind dieselben.
Weil Gäste höchstens alle 2 Minuten begrüßt werden (`greet-cooldown`), wartet die Demo vor Alex' Rückkehr
notfalls kurz. Installierte App: `OfficeCompanion.exe --demo`.

## Google Gemini zum Testen (nur Entwicklungsrechner)

Auf Rechnern ohne starke Grafikkarte kann das Sprachmodell zum Testen und für die Demo bei Google laufen:

1. `.env.example` nach `.env` kopieren (gleicher Ordner wie `start.bat`) und den Key aus
   [Google AI Studio](https://aistudio.google.com/apikey) bei `GOOGLE_API_KEY=` eintragen.
   **Den Key nur in die `.env` schreiben**: Sie wird nicht eingecheckt, `.env.example` schon.
2. Optional das Modell wählen: `scripts\list-google-models.bat` zeigt, was mit dem Key verfügbar ist.
   Dann `GOOGLE_MODEL` (Standard `gemini-3.5-flash-lite`) und `GOOGLE_EMBEDDING_MODEL` anpassen.
3. `start.bat` oder `start.bat -Demo` starten. Mit `GOOGLE_ENABLED=0` bleibt der Key stehen, die App
   arbeitet aber wieder lokal.

**Datenschutz:** Alles, was gesagt wird, geht dann an Google. Im kostenlosen Plan nutzt Google die Inhalte
zur Verbesserung seiner Produkte. Deshalb nur mit der Demo oder eigenen Testsätzen verwenden, nie mit echten
Personen. Whisper und Piper bleiben auf dem Rechner. Die App zeigt im Verlauf an, dass das Sprachmodell in
der Cloud läuft.

So eng ist die Ausnahme gefasst: Sonst sperrt die App jede Internetadresse fürs Sprachmodell. Freigegeben wird
nur `https://generativelanguage.googleapis.com` und nur, wenn `start.bat` einen Key in der `.env` findet
(`OC_CLOUD_LLM=1`). Über die Einstellungen lässt sich das nicht einschalten, und der Installer enthält keine
`.env`. Die Google-Werte überschreiben `config.json` nur für diesen Start; Speichern in den Einstellungen
schreibt weder Key noch Google-Adresse in `config.json`.

Hinweis zum Gedächtnis: Google-Embeddings passen nicht zu den lokalen (`bge-m3`). Erinnerungen, die mit dem
einen Modell gespeichert wurden, findet die Suche mit dem anderen nicht wieder. In der Demo ist das egal,
weil ihre Datenbank bei jedem Start leer ist.

## Proxy (Arbeitsrechner)

**Git** – im Repository-Ordner (Git Bash oder PowerShell), gilt nur für dieses Repository:

```bash
git config --local http.proxy "http://prx-p-l-man-01.bosys.otn.m.dasa.de:3128"
git config --local http.proxyAuthMethod negotiate
git config --local http.emptyAuth true
```

`negotiate` + `emptyAuth` melden Git mit dem Windows-Konto am Proxy an (Kerberos/NTLM) – kein Passwort
nötig. Zum ersten Klonen den Proxy direkt mitgeben:

```bash
git -c http.proxy="http://prx-p-l-man-01.bosys.otn.m.dasa.de:3128" -c http.proxyAuthMethod=negotiate -c http.emptyAuth=true clone <repo-url>
```

Bei „SSL certificate problem“ (Proxy bricht TLS auf): `git config --global http.sslBackend schannel`
(Git nutzt dann den Windows-Zertifikatsspeicher mit den Firmenzertifikaten).

**start.bat / Einrichtung:** Downloads (whisper.cpp, Modelle, JDK, Node) nehmen den Proxy aus den
Windows-Einstellungen bzw. aus `HTTPS_PROXY` und melden sich mit dem Windows-Konto an:

```bat
set HTTPS_PROXY=http://prx-p-l-man-01.bosys.otn.m.dasa.de:3128
start.bat
```

`npm install` verwendet die in npm konfigurierte Registry (z. B. das interne Nexus). Der separate
Electron-Binärdownload verwendet den Windows-authentifizierten Proxy, wenn einer in den
Windows-Einstellungen erkannt wird. Für Piper verwendet `uv` ein vorhandenes Python 3.12 oder 3.11
und den Python-Paketindex aus `%APPDATA%\pip\pip.ini`, falls vorhanden. Für den Backend-Build verwendet
`start.bat` ein installiertes Maven, falls vorhanden (und damit dessen `~/.m2/settings.xml`);
andernfalls wird der Maven Wrapper gestartet. Der Wrapper lädt seine Maven-Distribution über
`HTTPS_PROXY` oder den Windows-Proxy mit den Windows-Anmeldedaten. Für Maven-Abhängigkeiten kann
weiterhin eine Proxy-Konfiguration in `~/.m2/settings.xml` erforderlich sein. Wenn kein Python
installiert ist, muss `uv` Python selbst herunterladen; das funktioniert nicht an Proxys, die
ausschließlich Windows-Authentifizierung verlangen. In dem Fall am Arbeitsrechner am einfachsten den
**Installer** verwenden – er bringt alles mit (Java, App, whisper.cpp, Piper, Modelle) und braucht beim
ersten Start kein Internet.

## Einstellungen (⚙ oben rechts, Admin-PIN)

Beim ersten Öffnen wird eine Admin-PIN festgelegt (4–12 Ziffern, nach 5 Fehlversuchen 1 Minute Sperre).

- **Sprachmodell:** Provider (Ollama / OpenAI-kompatibel wie llama.cpp), Adresse (dieser Rechner oder ein Rechner im lokalen Netz),
  Modell und Embedding-Modell (Auswahl aus den installierten Modellen, wird automatisch geladen), Kontext, Temperatur, keep_alive,
  Anzahl Erinnerungen im Prompt, Zusammenfassungen an/aus
- **Speech:** Spracherkennung (Englisch oder automatisch), Whisper-Modell, Piper-/Kokoro-Stimme (alles Auswahllisten), Tempo
- **Assistent:** Name, Systemprompt, Gesprächsende nach Stille, Gastbegrüßung
- **Gesichtserkennung:** an/aus, Erkennungsschwelle, Mindestgröße, „gegangen nach“
- **Weather:** Wetter-Werkzeug an/aus, Standardort (z. B. „Hamburg, Germany“) mit Prüfen-Taste
- **Gedächtnis:** alle eingewilligten Personen – Einwilligung, Erinnerungen ansehen, Notizen
  hinzufügen, Erinnerungen löschen, Name/Rolle ändern, Person vollständig löschen
- **System:** Kiosk-Modus an/aus, PIN ändern, neu starten, App beenden

Gespeichert wird in `config.json`; „Jetzt neu starten“ übernimmt die Änderungen und lädt dabei neue
Modelle oder Stimmen herunter. Im Kiosk-Modus lässt sich die App nur über **System → App beenden** schließen.

## Datenschutz

- Keine Verbindungen nach außen (mit einer Ausnahme, s. u.): Das Backend lauscht nur auf 127.0.0.1, die
  App blockiert jede nicht-lokale Anfrage, alle Dienst-Adressen müssen auf diesem Rechner liegen (das Sprachmodell
  darf auf einem zweiten Rechner im lokalen Netz laufen, s. o.). Die
  REST-API nimmt nur Anfragen der eigenen App an (Origin-Prüfung).
- **Ausnahme Wetter:** Fragt jemand nach dem Wetter, holt die App es bei Open-Meteo
  (`api.open-meteo.com`, `geocoding-api.open-meteo.com` – nur diese beiden Adressen, nur https). Übertragen
  wird nur der Ortsname bzw. dessen Koordinaten, nie etwas über die Person. Die Abfrage läuft über das
  Netzwerk der App (Windows-Proxy samt Anmeldung). Abschaltbar unter Einstellungen → Weather.
- Bilder und Audio werden nie gespeichert oder geloggt; Audio wird nach der Transkription verworfen.
- Die Datenbank ist mit SQLCipher verschlüsselt. Der Schlüssel liegt mit Windows-Schutz (DPAPI) in
  `data\db.key.enc` – nur dieses Windows-Konto auf diesem Rechner kann ihn lesen.
- Gespeichert wird nur nach ausdrücklicher Einwilligung (mit Zeitpunkt, Wortlaut, Antwort und Version
  des Hinweistexts). Keine Anwesenheits- oder Leistungsstatistiken.
- **Ollama** selbst sucht in seiner Standardeinstellung nach Updates (eine Verbindung außerhalb dieser
  App). Wer das nicht möchte: in den Ollama-Einstellungen automatische Updates abschalten oder den
  Rechner ohne Internetzugang betreiben – OfficeCompanion braucht nach der Einrichtung kein Internet
  (außer für das Wetter).
- **Lizenz:** Die InsightFace-Modelle (buffalo_l) sind laut InsightFace nur für nicht-kommerzielle
  Forschung freigegeben. Für den Einsatz im Unternehmen bitte prüfen bzw. eine Lizenz anfragen.

## Sprachmodell auf einem zweiten Rechner

Die App (Kamera, Mikrofon, Spracherkennung, Sprachausgabe) läuft auf Rechner 1, das Sprachmodell
(Ollama) auf Rechner 2 mit Grafikkarte – beide im selben Netz.

**Rechner 2 (Ollama):**

1. Ollama im Netz erreichbar machen – Umgebungsvariable für den Benutzer setzen und Ollama neu starten
   (Taskleiste → Ollama → Quit, dann wieder öffnen):
   ```bat
   setx OLLAMA_HOST 0.0.0.0
   ```
2. Windows-Firewall: eingehend TCP-Port 11434 erlauben – am besten nur für Rechner 1
   (PowerShell als Administrator, IP von Rechner 1 einsetzen):
   ```powershell
   New-NetFirewallRule -DisplayName "Ollama for OfficeCompanion" -Direction Inbound -Protocol TCP -LocalPort 11434 -RemoteAddress 192.168.1.20 -Action Allow
   ```
3. Modelle wie gewohnt dort installieren (`ollama pull …`) – die App lädt nie Modelle herunter.

**Rechner 1 (App):** Einstellungen → Language model → Address auf `http://<rechner2>:11434` setzen
(IP wie `http://192.168.1.50:11434` oder Rechnername wie `http://gpu-pc:11434`), „Test connection“,
Modell aus der Liste wählen, speichern.

Datenschutz: Erlaubt sind nur Adressen im eigenen Netz (127.0.0.1, 10.x, 172.16–31.x, 192.168.x,
fd…/fe80…) bzw. Rechnernamen, die dorthin auflösen – eine Internet-Adresse wird abgelehnt.
Spracherkennung und Sprachausgabe bleiben immer auf Rechner 1. Ist Rechner 2 aus, startet die App
trotzdem und meldet „Language model not reachable“. Die Verbindung im Netz ist unverschlüsselt (HTTP) –
im Firmennetz in der Regel in Ordnung; über fremde Netze nur per VPN.

## Leistung

Gesichtserkennung auf der CPU (ONNX Runtime): Das Frontend schickt das nächste Kamerabild, sobald das
vorige ausgewertet ist (höchstens ~15 pro Sekunde); Gesichter werden über die Bilder verfolgt, ArcFace läuft
nur für neue Gesichter und alle 3 s zur Kontrolle – auf einem i5-Laptop ~70 ms pro Bild (~7 fps). Rahmen
und Landmarken werden im Frontend mit 60 fps weich interpoliert. Die GPU bleibt dem Sprachmodell
(Ollama hält es mit `keep_alive -1` im VRAM). Die Sprachausgabe beginnt nach dem ersten fertigen Satz;
die Latenzen jeder Runde stehen unten in der Statusleiste, die Bildrate unter dem Kamerabild.

## Struktur

```
backend/     Java 21 · Spring Boot 3 · Maven
  config/      Konfiguration, HTTP-Client, localhost-Prüfung
  db/          SQLCipher-Datenbank, Schema, PersonRepository
  process/     Starten/Überwachen von whisper-server und Piper
  speech/      STT (whisper.cpp), Filter gegen Whisper-Halluzinationen
  llm/         LLM-Clients (Ollama nativ, OpenAI-kompatibel) mit Werkzeugen, Satz-Splitter, Prompt
  tts/         TTS-Engines (Piper, Kokoro) hinter einem Interface
  face/        SCRFD, ArcFace, Tracking, Anwesenheit, Abgleich mit der Datenbank
  memory/      Embeddings (bge-m3), Erinnerungen, Vektorsuche
  dialog/      Dialog-Zustandsmaschine: Gespräch, Kennenlernen, Auskunft, Vergiss mich
  api/         Admin-API (PIN), Einstellungen, Lebenszyklus
  ws/          WebSocket-Endpunkt und Protokoll
frontend/    Electron · Vite · React · TypeScript
  src/main/      Fenster (Kiosk), app://-Protokoll, Backend-Prozess, DB-Schlüssel (DPAPI), Einrichtung
  src/renderer/  UI (KI-Visualisierung, Kamera, Kennenlernen, Meine Daten, Einstellungen), VAD, Audio
scripts/     start.ps1, setup.ps1, stop.ps1, lib.ps1
deployment/  build.ps1 (Installer), installer/officecompanion.iss
config/      default-config.json
```

## Entwicklung

```powershell
cd backend;  .\mvnw test                 # 51 Tests
cd frontend; npm run typecheck
cd backend;  .\mvnw spring-boot:run      # Backend allein (Entwicklungsschlüssel in runtime\data\dev-db.key)
cd frontend; $env:OC_WINDOWED='1'; npm run dev   # Frontend mit Hot Reload, ohne Kiosk
```

## WebSocket-Protokoll (`ws://127.0.0.1:8765/ws`)

Definitionen: `backend/.../ws/protocol/` und `frontend/src/renderer/src/ws/protocol.ts`. Textnachrichten
sind JSON mit `type`; binär: 1 Byte Typ + Nutzdaten (`0x01` Kamerabild JPEG, `0x02` Äußerung PCM 16 kHz,
`0x03` TTS-Audio mit 4 Byte Runden-ID + WAV).

| Richtung | `type` | Bedeutung |
|----------|--------|-----------|
| C → S | `hello`, `ping`, `camera` | Verbindung, Latenztest, Kamera an/aus |
| C → S | `user_text`, `speech_start`, `playback_done`, `cancel`, `reset_conversation` | Gespräch |
| C → S | `enrollment_start`, `enrollment_consent`, `enrollment_cancel` | Kennenlernen |
| C → S | `my_data_request`, `delete_my_memory`, `forget_me` | eigene Daten (nur erkannte Person) |
| S → C | `welcome`, `pong`, `services`, `status`, `metrics` | Verbindung, Dienste, Zustand, Latenzen |
| S → C | `transcript`, `assistant_text`, `tts_end`, `stop_audio`, `notice` | Gespräch |
| S → C | `faces`, `presence`, `enrollment`, `my_data` | Kamera, Kennenlernen, eigene Daten |
