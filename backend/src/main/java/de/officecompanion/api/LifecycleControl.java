package de.officecompanion.api;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sauberes Beenden, wenn das Backend von der Electron-App gestartet wurde:
 * <ul>
 *   <li>{@code POST /api/control/shutdown} mit dem Token aus {@code OC_CONTROL_TOKEN}</li>
 *   <li>Endet der Elternprozess ({@code OC_PARENT_PID}), beendet sich das Backend selbst.</li>
 * </ul>
 * So bleiben whisper-server und Piper nie verwaist zurück.
 */
@RestController
public class LifecycleControl {

    private static final Logger log = LoggerFactory.getLogger(LifecycleControl.class);

    private final ConfigurableApplicationContext context;
    private final String token;
    private final String parentPid;

    public LifecycleControl(ConfigurableApplicationContext context,
                            @Value("${OC_CONTROL_TOKEN:}") String token,
                            @Value("${OC_PARENT_PID:}") String parentPid) {
        this.context = context;
        this.token = token;
        this.parentPid = parentPid;
    }

    @PostMapping("/api/control/shutdown")
    public ResponseEntity<Void> shutdown(@RequestHeader(value = "X-OC-Control-Token", required = false) String given) {
        if (token.isBlank() || given == null
                || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        log.info("Beenden angefordert");
        exitSoon();
        return ResponseEntity.accepted().build();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void watchParent() {
        if (parentPid.isBlank()) {
            return;
        }
        ProcessHandle.of(Long.parseLong(parentPid)).ifPresentOrElse(
                parent -> parent.onExit().thenRun(() -> {
                    log.info("Elternprozess {} beendet – Backend fährt herunter", parentPid);
                    exitSoon();
                }),
                () -> {
                    log.info("Elternprozess {} existiert nicht mehr – Backend fährt herunter", parentPid);
                    exitSoon();
                });
    }

    private void exitSoon() {
        Thread.ofPlatform().name("shutdown").start(() -> {
            int code = SpringApplication.exit(context, () -> 0);
            System.exit(code);
        });
    }
}
