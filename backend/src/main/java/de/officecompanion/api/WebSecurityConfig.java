package de.officecompanion.api;

import de.officecompanion.config.WebSocketProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Die REST-API ist nur für die eigene App da: Anfragen aus Browsern mit fremdem Origin werden abgewiesen
 * (eine beliebige Webseite könnte sonst Anfragen an 127.0.0.1 schicken).
 */
@Configuration
public class WebSecurityConfig implements WebMvcConfigurer {

    private final WebSocketProperties origins;

    public WebSecurityConfig(WebSocketProperties origins) {
        this.origins = origins;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(origins.allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE")
                .allowedHeaders("*");
    }

    @Bean
    public FilterRegistrationBean<OncePerRequestFilter> originFilter() {
        var filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                String origin = request.getHeader("Origin");
                if (origin != null && !origins.allowedOrigins().contains(origin)) {
                    response.sendError(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                chain.doFilter(request, response);
            }
        };
        var reg = new FilterRegistrationBean<OncePerRequestFilter>(filter);
        reg.addUrlPatterns("/api/*");
        reg.setOrder(0);
        return reg;
    }
}
