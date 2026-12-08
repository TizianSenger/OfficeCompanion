# OfficeCompanion

Ein lokaler KI-Assistent fürs Büro: Er sieht über die Webcam, hört über das Mikrofon und antwortet
per Sprache. Personen, die ausdrücklich eingewilligt haben, erkennt er wieder und kennt ihren Namen,
ihre Rolle und frühere Gespräche. Alles läuft auf diesem Rechner – nichts geht in die Cloud.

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
| Piper (eigene Python-Umgebung über uv) | GitHub astral-sh/uv, PyPI | `runtime\tools\` |
| Stimme de_DE-thorsten-high | Hugging Face rhasspy/piper-voices | `runtime\models\piper\` |
| Gesichtsmodelle SCRFD + ArcFace (InsightFace buffalo_l) | GitHub deepinsight/insightface | `runtime\models\face\` |
| Ollama selbst (nur falls nicht installiert) | GitHub ollama | Ollama |

Jeder Download wird gegen seine SHA-256-Prüfsumme geprüft. **Sprachmodelle werden nie automatisch
heruntergeladen:** Welches der in Ollama installierten Modelle verwendet wird, wählst du unter
Einstellungen → Sprachmodell (Liste der installierten Modelle). Beim ersten Start wird ein vorhandenes
Modell derselben Familie übernommen (z. B. `qwen3.6:…`); fehlt das Modell, zeigt die App einen Hinweis.

**Installer:** `create-installer.bat` baut `deployment\dist\OfficeCompanion-Setup-<version>.exe`
(ohne Administratorrechte, eigene Java-Laufzeit). Daten liegen dann in `%LOCALAPPDATA%\OfficeCompanion`.

## Bedienung

| Sagen (oder Taste) | Was passiert |
|--------------------|--------------|
| einfach losreden | Gespräch; Antwort per Sprache, Untertitel und Verlauf |
| **„Lern mich kennen“** (Taste unter dem Kamerabild) | Erklärung, was gespeichert wird → nur ein eindeutiges **Ja** zählt → Name (mit Rückfrage) → Rolle → Gesicht aus 5 Blickrichtungen (8 Aufnahmen). Jede andere Antwort, „Abbrechen“ oder Gehen bricht ab – dann wird nichts gespeichert. |
| **„Was weißt du über mich?“** (Taste „Meine Daten“) | Liest alles Gespeicherte vor und zeigt es an; einzelne Erinnerungen lassen sich löschen |
| **„Vergiss mich“** | Rückfrage, dann werden Profil, Gesichtsvektoren, Erinnerungen, Gespräche und Einwilligung gelöscht |
| „Merk dir, dass …“ | Das Modell speichert den Fakt (`merke_dir`); im Verlauf erscheint „Gemerkt: …“ |

Gäste werden begrüßt und können ganz normal reden – über sie wird nichts gespeichert. Geht eine
Person aus dem Bild (6 s) oder ist 60 s Stille, endet das Gespräch; bei bekannten Personen wird es
vorher zusammengefasst und als Erinnerung gespeichert.

## Einstellungen (⚙ oben rechts, Admin-PIN)

Beim ersten Öffnen wird eine Admin-PIN festgelegt (4–12 Ziffern, nach 5 Fehlversuchen 1 Minute Sperre).

- **Sprachmodell:** Provider (Ollama / OpenAI-kompatibel wie llama.cpp), Adresse (nur localhost),
  Modell und Embedding-Modell (Auswahl aus den installierten Modellen, wird automatisch geladen), Kontext, Temperatur, keep_alive,
  Anzahl Erinnerungen im Prompt, Zusammenfassungen an/aus
- **Sprache:** Whisper-Modell und Sprache, Piper-Stimme und Tempo, Kokoro
- **Assistent:** Name, Systemprompt, Gesprächsende nach Stille, Gastbegrüßung
- **Gesichtserkennung:** an/aus, Erkennungsschwelle, Mindestgröße, „gegangen nach“
- **Gedächtnis:** alle eingewilligten Personen – Einwilligung, Erinnerungen ansehen, Notizen
  hinzufügen, Erinnerungen löschen, Name/Rolle ändern, Person vollständig löschen
- **System:** Kiosk-Modus an/aus, PIN ändern, neu starten, App beenden

Gespeichert wird in `config.json`; „Jetzt neu starten“ übernimmt die Änderungen und lädt dabei neue
Modelle oder Stimmen herunter. Im Kiosk-Modus lässt sich die App nur über **System → App beenden** schließen.

## Datenschutz

- Keine Verbindungen nach außen: Das Backend lauscht nur auf 127.0.0.1, die App blockiert jede
  nicht-lokale Anfrage, alle Dienst-Adressen müssen auf diesem Rechner liegen. Die REST-API nimmt nur
  Anfragen der eigenen App an (Origin-Prüfung).
- Bilder und Audio werden nie gespeichert oder geloggt; Audio wird nach der Transkription verworfen.
- Die Datenbank ist mit SQLCipher verschlüsselt. Der Schlüssel liegt mit Windows-Schutz (DPAPI) in
  `data\db.key.enc` – nur dieses Windows-Konto auf diesem Rechner kann ihn lesen.
- Gespeichert wird nur nach ausdrücklicher Einwilligung (mit Zeitpunkt, Wortlaut, Antwort und Version
  des Hinweistexts). Keine Anwesenheits- oder Leistungsstatistiken.
- **Ollama** selbst sucht in seiner Standardeinstellung nach Updates (eine Verbindung außerhalb dieser
  App). Wer das nicht möchte: in den Ollama-Einstellungen automatische Updates abschalten oder den
  Rechner ohne Internetzugang betreiben – OfficeCompanion braucht nach der Einrichtung kein Internet.
- **Lizenz:** Die InsightFace-Modelle (buffalo_l) sind laut InsightFace nur für nicht-kommerzielle
  Forschung freigegeben. Für den Einsatz im Unternehmen bitte prüfen bzw. eine Lizenz anfragen.

## Leistung

Gesichtserkennung auf der CPU (ONNX Runtime): Gesichter werden über die Bilder verfolgt, ArcFace läuft
nur für neue Gesichter und alle 3 s zur Kontrolle – auf einem i5-Laptop ~30–60 ms pro Bild. Die GPU
bleibt dem Sprachmodell (Ollama hält es mit `keep_alive -1` im VRAM). Die Sprachausgabe beginnt nach dem
ersten fertigen Satz; die Latenzen jeder Runde stehen unten in der Statusleiste.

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
cd backend;  .\mvnw test                 # 52 Tests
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
