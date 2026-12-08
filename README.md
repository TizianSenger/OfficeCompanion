# OfficeCompanion

Lokales KI-Büroterminal mit Sprache und (ab Schritt 3) einwilligungsbasierter Gesichtserkennung.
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

Nach einer Änderung `start.bat` neu ausführen (lädt z. B. eine neue Stimme automatisch).

## Struktur

```
backend/     Java 21 · Spring Boot 3 · Maven
  config/      Konfiguration, HTTP-Client, Origin-/localhost-Prüfung
  process/     Starten/Überwachen von whisper-server und Piper
  speech/      STT (whisper.cpp), Filter gegen Whisper-Halluzinationen
  llm/         LLM-Clients (Ollama nativ, OpenAI-kompatibel), Satz-Splitter, Prompt
  tts/         TTS-Engines (Piper, Kokoro) hinter einem Interface
  dialog/      Gesprächsrunden: STT → LLM (gestreamt) → TTS (satzweise), Unterbrechen
  ws/          WebSocket-Endpunkt und Protokoll
frontend/    Electron · Vite · React · TypeScript
  src/main/      Fenster, app://-Protokoll, Backend-Prozess, Einrichtung
  src/renderer/  UI, Silero VAD (lokal), Audiowiedergabe, WebSocket-Client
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
| S → C | `welcome`, `pong`, `services`, `status` | Verbindung, Dienste, Zustand |
| S → C | `transcript` | erkannter Text der Person |
| S → C | `assistant_text` | Antwort (Teilstücke, am Ende vollständig) |
| S → C | `tts_end`, `stop_audio` | Audio-Ende bzw. Abbruch einer Runde |
| S → C | `metrics` | Latenzen einer Runde |

Binär: 1 Byte Typ + Nutzdaten. `0x02` Äußerung (PCM 16 kHz mono 16 bit), `0x03` TTS-Audio
(4 Byte Runden-ID + WAV). Audio wird nie gespeichert oder geloggt.
