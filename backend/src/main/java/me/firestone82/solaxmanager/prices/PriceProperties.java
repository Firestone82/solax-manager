package me.firestone82.solaxmanager.prices;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param secondSupplyPrice what export to the second supply (switch LOW) is paid, Kč/kWh
 */
@ConfigurationProperties("prices")
public record PriceProperties(
        IntegrationMode mode,
        String baseUrl,
        Duration cacheTtl,
        Duration timeout,
        double secondSupplyPrice
) {
}
