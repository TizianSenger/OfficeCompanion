# Entwicklungstagebuch

Pro Commit ein Eintrag, neueste oben: Zeitstempel, was gemacht wurde, worauf man achten muss. So weiß jede
Person (und jede KI), die am Projekt weiterarbeitet, was zuletzt passiert ist. Geplantes steht in
[ROADMAP.md](ROADMAP.md).

## 2026-12-08 23:45 · Demo-Modus und Google Gemini zum Testen

**Demo-Modus** (`start.bat -Demo`, installiert `OfficeCompanion.exe --demo`):
- Eine simulierte Besucherin „Alex“ spielt ein Drehbuch in 9 Szenen durch: Ankommen als Gast, Wetter,
  Diagramm, Kennenlernen mit Kopfdrehung, Erinnerung, Gehen, Wiedererkennen, „What do you know about me?“,
  „Forget me“. Danach beginnt die Demo von vorn. Über der KI steht, was gerade gezeigt wird.
- Simuliert sind nur Kamerabild und Gesichtsvektor: MediaPipe-Gesichtsmodell (`backend/src/main/resources/demo/`,
  Apache-2.0) mit Blinzeln und Mundbewegung, ein synthetischer Merkmalsvektor statt eines Fotos.
- Echt laufen Whisper, das Sprachmodell, die Werkzeuge und Piper. Die Sätze der Besucherin erzeugt Piper, die App
  spielt sie hörbar ab und schickt sie dann durch Whisper. Speichern, Erkennen und Löschen laufen über die Datenbank.
- Eigene Datenbank `runtime\data-demo`, wird bei jedem Start geleert.
- Code: `backend/.../demo/` (DemoDirector = Drehbuch, DemoVision = simulierte Kamera, DemoFace = Projektion),
  `face/Vision.java` als gemeinsame Schnittstelle, `frontend/.../demo.ts`.
- Die Aufnahme-Karte beim Kennenlernen zeigt im Demo-Modus das Gesicht. Im echten Betrieb ist das Kamerabild
  dahinter unscharf, das ist noch offen.

**Google Gemini als Sprachmodell (nur Entwicklungsrechner ohne starke GPU):**
- Key in die `.env` (Vorlage `.env.example`, `.env` ist gitignored). `start.bat` setzt dann Provider, Adresse,
  Modell und Embedding-Modell per Umgebungsvariable. `scripts\list-google-models.bat` listet verfügbare Modelle.
- Datenschutz-Sperre: Freigegeben ist nur `https://generativelanguage.googleapis.com`, und nur mit `OC_CLOUD_LLM=1`
  aus der `.env`. Über die Einstellungen geht das nicht. Speichern schreibt weder Key noch Google-Adresse in
  `config.json`. Die App zeigt einen Hinweis im Verlauf.
- OpenAI-kompatible Clients nehmen jetzt Basisadressen mit Pfad (`OpenAiEndpoints`). Gemini-„thought_signature“
  bei Werkzeugaufrufen wird zurückgeschickt. Für Google wird `reasoning_effort: minimal` statt `none` gesendet.
- Free Tier: Google darf die Inhalte nutzen, deshalb nur mit der Demo oder eigenen Testsätzen.

**Sonstiges:** Offene Verbesserungen stehen jetzt als TODO-Liste in ROADMAP.md. Die Bühne liest Tabellenzeilen auch als Objekte oder Text, vorher blieben die Zellen leer.
Die Setup-Einrichtung startet bei Google-Key kein Ollama.

**Getestet:** 81 Backend-Tests grün, Frontend-Typprüfung ohne Fehler. Komplette Demo auf dem Laptop mit
`gemini-3.5-flash-lite` durchgelaufen (Wetterkarte, Diagramm, Kennenlernen, Wiedererkennen mit 81 %,
Löschen). Auf dem 5090-PC mit qwen3.6 noch nicht getestet.

## 2026-12-08 · Frühere Commits des Tages (kurz nachgetragen)

- 16:14 `fb59317` Roadmap: Blickerkennung, Timer/Erinnerungen, Grundrisse auf der Bühne, Besucherempfang
- 15:30 `0c67c24` Bühne neben der KI (Wetterkarte, Diagramme, Tabellen), LLM auf einem zweiten Rechner
- 15:04 `240e1c2` Manuelle JDK-Einrichtung dokumentiert
- 14:50 `f063e6c` Wetter-Werkzeug, volles Gesichtsnetz, robustere Kamera, Chatansicht nur mit Sprache
- 14:14 `5556390` JDKs mit zu alter C++-Laufzeit für ONNX Runtime überspringen
- 14:12 `81b6d90` Gesichtsnetz, Fixes für mehrere Personen, englische Konfiguration, Hochformat
- 13:19 `5cdbd6f` Rechner bleibt wach, solange die App läuft (abschaltbar)
- 13:13–13:57 Clone-Skript fürs Büro und Startfehler hinter dem Firmen-Proxy behoben
- 12:22 `8796900` App nur auf Englisch, Gesichtspunkte, schnellere Kamera, Modelle im Installer
- 11:24 `11db75f` Kennenlernen, Gedächtnis, Auskunft/Löschen, Einstellungen, Kiosk (1.0.0)
- 10:12 `dadcdb4` Gesichtserkennung im Gastmodus und neues UI
- 09:48 `1c954e8` Grundgerüst und Sprachkette
