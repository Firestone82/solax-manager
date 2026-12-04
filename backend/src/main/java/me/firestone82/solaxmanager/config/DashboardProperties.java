package me.firestone82.solaxmanager.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param allowControl   whether the dashboard may change anything (there is no login)
 * @param currency       currency the prices are shown in
 * @param pvPeak         installed PV peak, W
 * @param refreshSeconds how often the browser re-fetches
 */
@ConfigurationProperties("dashboard")
public record DashboardProperties(boolean allowControl, String currency, int pvPeak, int refreshSeconds) {
}
