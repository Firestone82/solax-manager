package me.firestone82.solaxmanager.weather;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

@Configuration
public class WeatherSourceConfig {

    @Bean
    public WeatherSource weatherSource(WeatherProperties properties, RestClient.Builder restClient, Clock clock) {
        if (properties.mode() == IntegrationMode.DISABLED) {
            return new WeatherSource() {
                @Override
                public Optional<List<WeatherHour>> fetch() {
                    return Optional.empty();
                }

                @Override
                public boolean isConfigured() {
                    return false;
                }
            };
        }
        MeteosourceClient client = new MeteosourceClient(properties, restClient, clock.getZone());
        return new WeatherSource() {
            @Override
            public Optional<List<WeatherHour>> fetch() {
                return client.fetch();
            }

            @Override
            public boolean isConfigured() {
                return properties.isConfigured();
            }
        };
    }
}
