package de.officecompanion.config;

import java.net.URI;
import java.util.Set;

/**
 * Datenschutz: Alle angebundenen Dienste müssen auf diesem Rechner laufen.
 * Eine Adresse außerhalb von localhost verhindert den Start.
 */
public final class LocalOnlyGuard {

    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "::1", "[::1]");

    private LocalOnlyGuard() {
    }

    public static URI requireLocal(String what, URI uri) {
        String host = uri.getHost();
        if (host == null || !LOOPBACK.contains(host.toLowerCase())) {
            throw new IllegalStateException(what + " muss auf localhost laufen (Datenschutz), konfiguriert ist: " + uri);
        }
        return uri;
    }
}
