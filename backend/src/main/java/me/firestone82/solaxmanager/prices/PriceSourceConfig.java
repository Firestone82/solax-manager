package me.firestone82.solaxmanager.prices;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.util.Optional;

@Configuration
public class PriceSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(PriceSourceConfig.class);

    @Bean
    public PriceSource priceSource(PriceProperties properties, RestClient.Builder restClient) {
        if (properties.mode() == IntegrationMode.DISABLED) {
            log.warn("Prices | disabled (prices.mode=DISABLED) - nothing depending on the spot price will act");
            return Optional::empty;
        }
        log.info("Prices | {}", properties.baseUrl());
        return new SpotPriceClient(properties, restClient);
    }
}
