package de.officecompanion.demo;

import de.officecompanion.config.OfficeCompanionProperties;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Demo-Modus ({@code OC_DEMO=1}, z. B. {@code start.bat -Demo}): Statt Kamera und Mikrofon spielt eine
 * simulierte Person ein Drehbuch durch. Spracherkennung, Sprachmodell, Sprachausgabe, Werkzeuge und das
 * Speichern laufen echt.
 *
 * <p>Die Demo hat einen eigenen Datenordner ({@code <home>/data-demo}), der bei jedem Start geleert wird –
 * echte Personen und Erinnerungen werden nie angefasst.
 */
@Component
public class DemoMode {

    private final boolean active;

    public DemoMode(@Value("${OC_DEMO:false}") boolean active) {
        this.active = active;
    }

    public boolean active() {
        return active;
    }

    /** Ordner für die Datenbank: im Demo-Modus getrennt von den echten Daten. */
    public Path dataDir(OfficeCompanionProperties props) {
        return active ? props.homeDir().resolve("data-demo") : props.dataDir();
    }
}
