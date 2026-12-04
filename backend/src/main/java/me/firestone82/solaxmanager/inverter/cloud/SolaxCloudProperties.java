package me.firestone82.solaxmanager.inverter.cloud;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("solax.cloud")
public record SolaxCloudProperties(
        IntegrationMode mode,
        String baseUrl,
        String clientId,
        String clientSecret,
        String plantId,
        String inverterSn,
        String batterySn,
        int businessType,
        Duration cacheTtl,
        Duration timeout,
        Duration tokenRefreshMargin,
        boolean exitWithPushPower,
        int workModeMinSoc,
        int workModeChargeUpperSoc
) {

    public boolean isConfigured() {
        return notBlank(clientId) && notBlank(clientSecret) && notBlank(inverterSn);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
