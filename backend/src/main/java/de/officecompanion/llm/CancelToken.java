package de.officecompanion.llm;

import java.io.Closeable;
import java.io.IOException;

/**
 * Abbruchsignal für eine laufende Antwort (z. B. wenn die Person dazwischenspricht).
 * Eine registrierte Ressource (der HTTP-Stream) wird beim Abbruch geschlossen, damit ein
 * blockierendes Lesen sofort endet.
 */
public final class CancelToken {

    private volatile boolean cancelled;
    private Closeable resource;

    public boolean isCancelled() {
        return cancelled;
    }

    public void cancel() {
        Closeable toClose;
        synchronized (this) {
            cancelled = true;
            toClose = resource;
            resource = null;
        }
        closeQuietly(toClose);
    }

    /** Registriert die Ressource; ist schon abgebrochen, wird sie sofort geschlossen. */
    public void onCancel(Closeable closeable) {
        boolean closeNow;
        synchronized (this) {
            closeNow = cancelled;
            if (!closeNow) {
                resource = closeable;
            }
        }
        if (closeNow) {
            closeQuietly(closeable);
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (IOException | RuntimeException ignored) {
            // egal
        }
    }
}
