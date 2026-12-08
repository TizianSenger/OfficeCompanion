package de.officecompanion.config;

import de.officecompanion.ws.TerminalWebSocketHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * Roher WebSocket-Endpunkt (kein STOMP): JSON-Textnachrichten für Steuerung/Chat,
 * Binärnachrichten für Kamerabilder und Audio (ab Schritt 2/3).
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final TerminalWebSocketHandler handler;
    private final WebSocketProperties properties;

    public WebSocketConfig(TerminalWebSocketHandler handler, WebSocketProperties properties) {
        this.handler = handler;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Origin-Prüfung verhindert, dass beliebige Webseiten im Browser sich mit
        // ws://127.0.0.1 verbinden können.
        registry.addHandler(handler, properties.path())
                .setAllowedOrigins(properties.allowedOrigins().toArray(String[]::new));
    }

    @Bean
    public ServletServerContainerFactoryBean webSocketContainer() {
        var container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(properties.maxTextMessageBytes());
        container.setMaxBinaryMessageBufferSize(properties.maxBinaryMessageBytes());
        return container;
    }
}
