package me.firestone82.solaxmanager.weather;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Meteosource free tier, {@code /v1/free/point} with the hourly section.
 */
public class MeteosourceClient implements WeatherSource {

    private static final Logger log = LoggerFactory.getLogger(MeteosourceClient.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(Hourly hourly) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Hourly(List<Hour> data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Hour(String date, String weather, String summary, Double temperature,
                @JsonProperty("cloud_cover") CloudCover cloudCover) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CloudCover(Double total) {
    }

    private final WeatherProperties properties;
    private final RestClient http;
    private final ZoneId zone;

    public MeteosourceClient(WeatherProperties properties, RestClient.Builder builder, ZoneId zone) {
        this.properties = properties;
        this.zone = zone;

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .proxy(ProxySelector.getDefault())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(properties.timeout());

        String base = properties.url().endsWith("/") ? properties.url() : properties.url() + "/";
        this.http = builder.clone().baseUrl(base).requestFactory(factory).build();
    }

    @Override
    public Optional<List<WeatherHour>> fetch() {
        if (!properties.isConfigured()) {
            return Optional.empty();
        }

        try {
            boolean coordinates = properties.lat() != null && properties.lon() != null;
            Response response = http.get()
                    .uri(uri -> {
                        uri.path("v1/free/point")
                                .queryParam("sections", "hourly")
                                .queryParam("timezone", zone.getId())
                                .queryParam("language", "en")
                                .queryParam("units", "metric");
                        if (coordinates) {
                            uri.queryParam("lat", properties.lat()).queryParam("lon", properties.lon());
                        } else {
                            uri.queryParam("place_id", properties.placeId());
                        }
                        return uri.build();
                    })
                    .header("X-API-Key", properties.key())
                    .retrieve()
                    .body(Response.class);

            if (response == null || response.hourly() == null || response.hourly().data() == null) {
                log.warn("Weather | empty forecast");
                return Optional.empty();
            }

            return Optional.of(response.hourly().data().stream()
                    .filter(h -> h.date() != null)
                    .map(this::toHour)
                    .toList());
        } catch (RestClientResponseException e) {
            log.error("Weather | forecast request failed with HTTP {} - {}", e.getStatusCode().value(),
                    e.getResponseBodyAsString());
        } catch (RestClientException e) {
            log.warn("Weather | forecast request failed: {}", e.getMessage());
        }

        return Optional.empty();
    }

    private WeatherHour toHour(Hour h) {
        WeatherType type = WeatherType.parse(h.weather());
        Double cloud = h.cloudCover() == null ? null : h.cloudCover().total();
        return new WeatherHour(
                LocalDateTime.parse(h.date()).atZone(zone).toInstant(),
                WeatherType.quality(type, cloud),
                type.name(),
                cloud,
                h.temperature(),
                h.summary());
    }
}
