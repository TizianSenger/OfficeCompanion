package de.officecompanion.api;

import de.officecompanion.db.PersonRepository;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Admin-PIN (PBKDF2-Hash in der verschlüsselten Datenbank) und kurzlebige Sitzungstoken.
 * Nach 5 falschen Versuchen ist die Anmeldung für eine Minute gesperrt.
 */
@Component
public class AdminAuth {

    private static final String PIN_KEY = "admin_pin";
    private static final int ITERATIONS = 120_000;
    private static final Duration SESSION = Duration.ofMinutes(30);
    private static final int MAX_FAILURES = 5;
    private static final Duration LOCKOUT = Duration.ofMinutes(1);

    private final PersonRepository repo;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    private int failures;
    private long lockedUntil;

    public AdminAuth(PersonRepository repo) {
        this.repo = repo;
    }

    public boolean pinSet() {
        return repo.setting(PIN_KEY).isPresent();
    }

    public synchronized String setup(String pin) {
        if (pinSet()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Die PIN ist bereits gesetzt.");
        }
        validate(pin);
        repo.setSetting(PIN_KEY, hash(pin));
        return newSession();
    }

    public synchronized String login(String pin) {
        long now = System.currentTimeMillis();
        if (now < lockedUntil) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Zu viele Versuche – bitte kurz warten.");
        }
        String stored = repo.setting(PIN_KEY)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "Noch keine PIN gesetzt."));
        if (pin == null || !verify(pin, stored)) {
            if (++failures >= MAX_FAILURES) {
                failures = 0;
                lockedUntil = now + LOCKOUT.toMillis();
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falsche PIN.");
        }
        failures = 0;
        return newSession();
    }

    public synchronized void changePin(String newPin) {
        validate(newPin);
        repo.setSetting(PIN_KEY, hash(newPin));
    }

    /** Prüft das Token und verlängert die Sitzung. */
    public void require(String token) {
        long now = System.currentTimeMillis();
        sessions.values().removeIf(exp -> exp < now);
        if (token == null || sessions.computeIfPresent(token, (k, v) -> now + SESSION.toMillis()) == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bitte mit der Admin-PIN anmelden.");
        }
    }

    public void logout(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }

    private String newSession() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        String token = HexFormat.of().formatHex(b);
        sessions.put(token, System.currentTimeMillis() + SESSION.toMillis());
        return token;
    }

    private static void validate(String pin) {
        if (pin == null || !pin.matches("\\d{4,12}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Die PIN muss aus 4 bis 12 Ziffern bestehen.");
        }
    }

    private String hash(String pin) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return "pbkdf2$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(derive(pin, salt, ITERATIONS));
    }

    private static boolean verify(String pin, String stored) {
        String[] parts = stored.split("\\$");
        if (parts.length != 4) {
            return false;
        }
        byte[] salt = Base64.getDecoder().decode(parts[2]);
        byte[] expected = Base64.getDecoder().decode(parts[3]);
        return MessageDigest.isEqual(expected, derive(pin, salt, Integer.parseInt(parts[1])));
    }

    private static byte[] derive(String pin, byte[] salt, int iterations) {
        try {
            KeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
