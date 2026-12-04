package me.firestone82.solaxmanager.weather;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("weather")
public record WeatherProperties(
        IntegrationMode mode,
        String url,
        String key,
        Double lat,
        Double lon,
        String placeId,
        Duration cacheTtl,
        Duration timeout
) {

    public boolean isConfigured() {
        return key != null && !key.isBlank() && ((lat != null && lon != null) || (placeId != null && !placeId.isBlank()));
    }
}
