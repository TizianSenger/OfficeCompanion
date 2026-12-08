package de.officecompanion.config;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Set;

/**
 * Datenschutz: Wohin die App Gesprächsinhalte schicken darf.
 *
 * <ul>
 *   <li>{@link #requireLocal}: nur dieser Rechner (Spracherkennung, Piper – laufen als eigene Prozesse).</li>
 *   <li>{@link #requireLocalNetwork}: dieser Rechner oder ein Rechner im eigenen Netz (private Adressen,
 *       z. B. 192.168.x.x, 10.x.x.x, oder ein Rechnername, der dorthin auflöst) – für das Sprachmodell und
 *       Kokoro, die auf einem zweiten Rechner mit Grafikkarte laufen können. Adressen im Internet bleiben
 *       gesperrt.</li>
 * </ul>
 */
public final class LocalOnlyGuard {

    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "::1", "[::1]");

    /** Auflösen von Rechnernamen (für Tests austauschbar). */
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static volatile Resolver resolver = InetAddress::getAllByName;

    private LocalOnlyGuard() {
    }

    public static URI requireLocal(String what, URI uri) {
        String host = uri.getHost();
        if (host == null || !LOOPBACK.contains(host.toLowerCase())) {
            throw new IllegalStateException(what + " must run on localhost (privacy), configured: " + uri);
        }
        return uri;
    }

    /** Dieser Rechner oder ein Rechner im lokalen Netz; sonst IllegalStateException. */
    public static URI requireLocalNetwork(String what, URI uri) {
        String host = uri.getHost();
        if (host == null) {
            throw new IllegalStateException(what + " has no host: " + uri);
        }
        if (LOOPBACK.contains(host.toLowerCase())) {
            return uri;
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host.replace("[", "").replace("]", ""));
        } catch (UnknownHostException e) {
            // Rechner gerade aus oder Name (noch) nicht bekannt: nicht erreichbar heißt auch, dass nichts
            // hingeht. Die Dienstanzeige meldet "nicht erreichbar"; die App startet trotzdem.
            return uri;
        }
        for (InetAddress a : addresses) {
            if (!isLocalNetwork(a)) {
                throw new IllegalStateException(what + " must be on this computer or in the local network (privacy) – "
                        + host + " is " + a.getHostAddress() + ", an internet address.");
            }
        }
        return uri;
    }

    /** Loopback, private IPv4-Bereiche (10/8, 172.16/12, 192.168/16), Link-local, IPv6 ULA (fc00::/7). */
    public static boolean isLocalNetwork(InetAddress a) {
        if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()) {
            return true;
        }
        return a instanceof Inet6Address && (a.getAddress()[0] & 0xFE) == 0xFC;
    }

    /** Nur für Tests. */
    static void setResolver(Resolver r) {
        resolver = r;
    }
}
