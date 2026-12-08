# OfficeCompanion

Lokales KI-Büroterminal mit Sprache und Gesichtserkennung (Gastmodus; Personen nur nach Einwilligung ab Schritt 4).
Alles läuft lokal; das Backend lauscht nur auf `127.0.0.1`, die App blockiert jede Verbindung nach außen.

## Starten

```
start.bat
```

Beim ersten Mal prüft `start.bat` alles und lädt Fehlendes herunter (einmalig, einige GB):

| Was | Woher | Wohin |
|-----|-------|-------|
| JDK 21, Node.js (nur falls nicht installiert) | Microsoft / nodejs.org | `runtime\tools\` |
| whisper.cpp-Server (CUDA bei NVIDIA, sonst CPU) | GitHub ggml-org/whisper.cpp | `runtime\tools\whisper\` |
| Whisper-Modell large-v3-turbo | Hugging Face | `runtime\models\whisper\` |
| Piper (eigene Python-Umgebung über uv) | GitHub astral-sh/uv, PyPI | `runtime\tools\` |
| Stimme de_DE-thorsten-high | Hugging Face rhasspy/piper-voices | `runtime\models\piper\` |
| Gesichtsmodelle SCRFD + ArcFace (aus InsightFace buffalo_l) | GitHub deepinsight/insightface | `runtime\models\face\` |
| Ollama + Modelle (nur falls fehlend) | GitHub ollama / `ollama pull` | Ollama |

Jeder Download wird gegen seine SHA-256-Prüfsumme geprüft. Danach startet `start.bat` in Sekunden.
Ist in Ollama beim ersten Start schon ein Modell derselben Familie vorhanden (z. B. `qwen3.6:…`),
wird es übernommen statt neu geladen.

Die App startet das Backend, das Backend startet whisper-server und Piper – und beendet sie wieder,
auch wenn die App abstürzt.

## Installer bauen (.exe)

```
create-installer.bat
```

Ergebnis in `deployment\dist\`: `OfficeCompanion-Setup-<version>.exe` (ohne Administratorrechte) und
eine ZIP. Die App bringt ihre eigene Java-Laufzeit mit. Werkzeuge und Modelle lädt sie beim ersten
Start mit Fortschrittsanzeige nach `%LOCALAPPDATA%\OfficeCompanion`. Version: `backend\pom.xml`.

## Konfiguration

`runtime\config.json` (installiert: `%LOCALAPPDATA%\OfficeCompanion\config.json`), angelegt aus
[config/default-config.json](config/default-config.json). Alle Schlüssel und Standardwerte:
[application.yml](backend/src/main/resources/application.yml). Wichtige Einstellungen:

| Schlüssel | Standard | Bedeutung |
|-----------|----------|-----------|
| `llm.provider` | `ollama` | `ollama` oder `openai` (llama.cpp-Server, LM Studio …) |
| `llm.model` | `qwen3.6:35b-a3b` | Modell austauschen, z. B. `qwen3.6:27b` |
| `llm.keep-alive` | `-1` | Ollama: Modell dauerhaft im VRAM halten |
| `stt.model-file` | `ggml-large-v3-turbo.bin` | Whisper-Modell |
| `tts.engine` | `piper` | `piper` oder `kokoro` (OpenAI-kompatibler Server) |
| `tts.piper.voice` | `de_DE-thorsten-high` | Piper-Stimme |
| `conversation.idle-timeout` | `60s` | Gesprächsende nach Stille (Verlauf wird verworfen) |
| `face.enabled` | `true` | Gesichtserkennung an/aus |
| `face.detector-size` | `320` | Detektor-Auflösung (größer = auch kleinere/fernere Gesichter, langsamer) |
| `face.min-face-size` | `60` | kleinere Gesichter (Pixel) werden ignoriert – Leute weiter hinten |
| `face.leave-timeout` | `6s` | so lange ohne Gesicht, bis das Gespräch endet |
| `face.greet-guests` | `true` | Gäste beim Ankommen begrüßen |

Nach einer Änderung `start.bat` neu ausführen (lädt z. B. eine neue Stimme automatisch).

## Gesichtserkennung

Das Frontend schickt alle 500 ms ein Kamerabild an das lokale Backend. SCRFD findet Gesichter,
ArcFace berechnet für **neue** Gesichter einen Merkmalsvektor (danach werden sie über die Bilder
verfolgt, das Hauptgesicht wird alle 3 s neu abgeglichen). Läuft auf der CPU (ONNX Runtime):
auf einem i5-Laptop ~30 ms pro Bild, mit neuem Gesicht ~140 ms – die GPU bleibt dem LLM.

- **Gäste:** Bild und Vektor werden nur im Arbeitsspeicher verwendet und sofort verworfen – nichts
  wird gespeichert oder geloggt, es gibt keine Anwesenheitsdaten.
- Steht jemand ~1 s vor dem Terminal, begrüßt ihn der Assistent; geht er (6 s ohne Gesicht), endet
  das Gespräch und der Verlauf wird verworfen. Kamera aus beendet das Gespräch nicht.
- **Lizenz:** Die InsightFace-Modelle (buffalo_l) sind laut InsightFace nur für nicht-kommerzielle
  Forschung freigegeben. Für den Einsatz im Unternehmen bitte prüfen bzw. eine Lizenz anfragen –
  oder auf frei lizenzierte Modelle wechseln (z. B. YuNet + SFace aus dem OpenCV-Zoo).

## Struktur

```
backend/     Java 21 · Spring Boot 3 · Maven
  config/      Konfiguration, HTTP-Client, Origin-/localhost-Prüfung
  process/     Starten/Überwachen von whisper-server und Piper
  speech/      STT (whisper.cpp), Filter gegen Whisper-Halluzinationen
  llm/         LLM-Clients (Ollama nativ, OpenAI-kompatibel), Satz-Splitter, Prompt
  tts/         TTS-Engines (Piper, Kokoro) hinter einem Interface
  dialog/      Gesprächsrunden: STT → LLM (gestreamt) → TTS (satzweise), Unterbrechen
  face/        SCRFD, ArcFace, Tracking, Anwesenheit (VisionSession)
  ws/          WebSocket-Endpunkt und Protokoll
frontend/    Electron · Vite · React · TypeScript
  src/main/      Fenster, app://-Protokoll, Backend-Prozess, Einrichtung
  src/renderer/  UI (KI-Visualisierung, Kamera), Silero VAD (lokal), Audio, WebSocket-Client
scripts/     start.ps1, setup.ps1, stop.ps1, lib.ps1
deployment/  build.ps1 (Installer), installer/officecompanion.iss
config/      default-config.json
```

## Entwicklung

```powershell
cd backend;  .\mvnw spring-boot:run      # Backend (nutzt ..\runtime)
cd frontend; npm run dev                 # Frontend mit Hot Reload
cd backend;  .\mvnw test                 # Tests
cd frontend; npm run typecheck
```

## WebSocket-Protokoll (`ws://127.0.0.1:8765/ws`)

Textnachrichten sind JSON mit `type`. Definitionen: `backend/.../ws/protocol/` und
`frontend/src/renderer/src/ws/protocol.ts`.

| Richtung | `type` | Bedeutung |
|----------|--------|-----------|
| C → S | `hello`, `ping` | Verbindungsaufbau, Latenztest |
| C → S | `user_text` | getippter Text (gleiche Kette wie Sprache) |
| C → S | `speech_start` | VAD hat Sprache erkannt → laufende Antwort abbrechen |
| C → S | `playback_done` | Audio einer Runde fertig abgespielt |
| C → S | `cancel`, `reset_conversation` | Stopp / Verlauf verwerfen |
| C → S | `camera` | Kamera an/aus |
| S → C | `welcome`, `pong`, `services`, `status` | Verbindung, Dienste, Zustand |
| S → C | `transcript` | erkannter Text der Person |
| S → C | `assistant_text` | Antwort (Teilstücke, am Ende vollständig) |
| S → C | `tts_end`, `stop_audio` | Audio-Ende bzw. Abbruch einer Runde |
| S → C | `metrics` | Latenzen einer Runde |
| S → C | `faces`, `presence` | Gesichter im Bild (relativ), wer vor dem Terminal steht |

Binär: 1 Byte Typ + Nutzdaten. `0x01` Kamerabild (JPEG), `0x02` Äußerung (PCM 16 kHz mono 16 bit), `0x03` TTS-Audio
(4 Byte Runden-ID + WAV). Bilder und Audio werden nie gespeichert oder geloggt.
