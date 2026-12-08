# Roadmap – geplante Fähigkeiten

Vorgemerkte Ideen für die nächsten Ausbaustufen (Stand: 8. Dezember 2026). Reihenfolge = Liste, keine Priorität.

## Nur reagieren, wenn jemand die KI anschaut

**Problem:** Ohne Tastatur hört das Mikrofon dauerhaft zu und reagiert auch auf Gespräche im Hintergrund.

**Idee:** Aus dem Gesichtsnetz (MediaPipe Face Mesh, 478 Punkte) die Kopfhaltung (Gieren/Nicken) und
die Blickrichtung (Iris-Punkte 468–477) bestimmen. Die KI nimmt eine Äußerung nur an, wenn die sprechende
Person zum Terminal schaut. Optional zusätzlich ein Aktivierungswort („Hey Companion“) als Alternative,
z. B. umschaltbar in den Einstellungen.

**Offene Fragen:** Schwelle für „schaut her“ (Winkel), Verhalten bei mehreren Personen im Bild,
Verhalten ohne Kamera (dann nur Aktivierungswort).

## Timer, Erinnerungen, Uhrzeit, Zeitzonen

**Idee:** Werkzeuge für das Sprachmodell, z. B. „Erinnere mich in 10 Minuten ans Meeting“,
„Stell einen Timer auf 5 Minuten“, „Wie spät ist es in New York?“. Laufende Timer als Countdown-Karte
auf der Bühne; zum Ablauf ein Signalton und eine gesprochene Erinnerung.

**Offene Fragen:** Erinnerungen nur für die laufende Sitzung oder auch für bekannte Personen speichern
(dann nur mit Einwilligung, wie beim Gedächtnis)? Was passiert, wenn die Person beim Ablauf nicht mehr da ist?

## Wegweiser und Bilder auf der Bühne

**Idee:** „Wo ist Raum Atlantic?“ → Grundriss des Stockwerks auf der Bühne mit markiertem Raum und Weg
vom Terminal aus. Grundrisse und Raumliste legt der Admin lokal ab (z. B. `runtime\data\floorplans\` + eine
Datei mit Raumnamen, Stockwerk und Position auf dem Plan). Die Bühne hat das Kartenformat für Bilder schon
(`StageCard.Data.image`); daraus wird ein eigener Kartentyp mit Markierung.

**Offene Fragen:** Format der Raumdaten, Pflege im Admin-Bereich (hochladen, Räume auf dem Plan anklicken).

## Besucherempfang

**Idee:** Ein Gast sagt „Ich habe einen Termin mit Frau X“ → die KI fragt nach dem Namen des Gastes,
benachrichtigt die Gastgeberin (Teams-Nachricht oder E-Mail) und sagt dem Gast, wo er warten kann bzw. dass
er abgeholt wird. Ohne Gesichtserkennung oder Speicherung des Gastes (Gäste bleiben Gäste).

**Voraussetzung:** Anbindung an Microsoft 365 (Microsoft Graph: Teams-Chat/Mail, Personensuche im
Firmenverzeichnis) – braucht eine Freigabe und ein Dienstkonto durch die IT. Bis dahin denkbar: Liste der
Ansprechpartner lokal pflegen und per SMTP-Mail benachrichtigen.

**Datenschutz:** Das ist eine Verbindung nach außen (Microsoft 365) – wie beim Wetter abschaltbar und in der
README zu dokumentieren; übertragen werden nur Gastname und Termin-Hinweis.

## TODO – offene Verbesserungen (Stand: 8. Dezember 2026)

- [ ] **Live-Vorschau beim Kennenlernen (echter Betrieb):** Während der Gesichtsaufnahme liegt das
  Kennenlernen-Fenster über dem unscharfen Kamerabild – die Person sieht sich nicht, soll aber den Kopf drehen.
  Kleines Kamerabild mit Gesichtsnetz in die Aufnahme-Karte (im Demo-Modus schon so).
- [ ] **Demo auf dem 5090-PC testen** (qwen3.6, Whisper auf der GPU) und ein Bildschirmvideo aufnehmen.
- [ ] **Start im Büro prüfen:** Läuft `start.bat` hinter dem Proxy jetzt durch? Dann `error.txt` aus dem
  Repository entfernen (alter Fehler-Log).
- [ ] **`runtime/logs/backend.log` und `runtime/hs_err_pid*.log` aus dem Repository nehmen:** Laufzeitdateien, ändert sich bei jedem Start
  (`git rm --cached`, `runtime/**` ist ohnehin in .gitignore).
- [ ] **`main`-Branch anlegen:** Es gibt nur `feature/grundgeruest-sprachkette` – für Pull Requests einen
  Hauptzweig einrichten.
- [ ] **Leere Tabellen auf der Bühne nachverfolgen:** Einmal kamen Zeilen in unbekanntem Format (inzwischen
  werden Objekte und Text gelesen). Werkzeug-Argumente bei Parse-Problemen ins Log schreiben, um die Ursache
  zu finden.
- [ ] **Demo nach Abbruch aufräumen:** Bricht das Drehbuch mitten im Ablauf ab, bleibt Alex in der
  Demo-Datenbank; die nächste Runde sagt dann „I already know you“. Beim Neustart der Runde die Demo-Daten leeren.
- [ ] **Gedächtnis beim Wechsel des Embedding-Modells:** Erinnerungen von bge-m3 und Google-Embeddings passen nicht
  zusammen. Beim Wechsel neu berechnen oder das Modell pro Erinnerung speichern.
