package de.officecompanion.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.demo.DemoMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Verschlüsselte SQLite-Datenbank (SQLCipher) unter {@code <home>/data/officecompanion.db}.
 *
 * <p>Der Schlüssel kommt von der App ({@code OC_DB_KEY}); sie bewahrt ihn mit Windows-Schutz (DPAPI)
 * auf, sodass die Datei auf einem anderen Rechner oder Konto nicht lesbar ist. Nur in der Entwicklung
 * ohne App wird ein Schlüssel in {@code data/dev-db.key} angelegt.
 */
@Configuration
public class DatabaseConfig {

    private static final Logger log = LoggerFactory.getLogger(DatabaseConfig.class);

    @Bean(destroyMethod = "close")
    public DataSource dataSource(OfficeCompanionProperties props, DemoMode demo, @Value("${OC_DB_KEY:}") String envKey)
            throws IOException {
        Path dataDir = demo.dataDir(props);
        Files.createDirectories(dataDir);
        String key = resolveKey(dataDir, envKey);
        Path db = dataDir.resolve("officecompanion.db");
        if (demo.active()) {
            // Jede Demo beginnt ohne gespeicherte Personen.
            for (String suffix : new String[] {"", "-journal", "-wal", "-shm"}) {
                Files.deleteIfExists(dataDir.resolve("officecompanion.db" + suffix));
            }
            log.info("Demo mode: using an empty database in {}", dataDir);
        }

        var config = new HikariConfig();
        // SQLCipher 4 (willena sqlite-jdbc). Der Schlüssel ist ein zufälliger Hex-String.
        config.setJdbcUrl("jdbc:sqlite:file:" + db.toAbsolutePath().toString().replace('\\', '/')
                + "?cipher=sqlcipher&legacy=4&key=" + key);
        config.setMaximumPoolSize(1); // SQLite: ein Schreiber
        config.setConnectionInitSql("PRAGMA foreign_keys = ON");
        config.setPoolName("officecompanion-db");
        return new HikariDataSource(config);
    }

    static String resolveKey(Path dataDir, String envKey) throws IOException {
        if (envKey != null && !envKey.isBlank()) {
            if (!envKey.matches("[0-9a-fA-F]{32,128}")) {
                throw new IllegalStateException("OC_DB_KEY must be a hex key");
            }
            return envKey;
        }
        if (Files.exists(dataDir.resolve("db.key.enc"))) {
            throw new IllegalStateException("The database is encrypted with a Windows-protected key – "
                    + "please start the backend through the app (start.bat).");
        }
        Path devKey = dataDir.resolve("dev-db.key");
        if (!Files.exists(devKey)) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            Files.writeString(devKey, HexFormat.of().formatHex(bytes), StandardCharsets.US_ASCII);
            log.warn("Development mode: database key created unprotected in {}", devKey);
        }
        return Files.readString(devKey, StandardCharsets.US_ASCII).strip();
    }
}
