package de.officecompanion.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "officecompanion.websocket")
public record WebSocketProperties(
        @NotBlank String path,
        @NotEmpty List<String> allowedOrigins,
        @Positive int maxTextMessageBytes,
        @Positive int maxBinaryMessageBytes) {
}
