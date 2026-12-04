package me.firestone82.solaxmanager.automation.export;

import me.firestone82.solaxmanager.common.TimeOfDay;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("automation.export")
public record ExportProperties(
        boolean enabled,
        String cron,
        String activeFrom,
        String activeTo,
        Power power,
        Price price,
        Midday midday
) {

    /**
     * @param maximum full export allowed on the grid connection, W
     * @param minimum "do not export" - not zero, so the meter stays stable, W
     * @param midday  limit during the sunny midday reduction, W
     */
    public record Power(int maximum, int minimum, int midday) {
    }

    /**
     * Hysteresis on the spot price (metered grid only).
     *
     * @param closeBelow       export closes when the current price is below this, Kč/kWh
     * @param openAt           ... and reopens only at or above this
     * @param openConfirmSlots ... for this many consecutive quarter hours from now
     */
    public record Price(double closeBelow, double openAt, int openConfirmSlots) {
    }

    /**
     * @param maxQuality only when the forecast for the window is at or below this (really sunny)
     */
    public record Midday(boolean enabled, String from, String to, double maxQuality) {
    }

    public TimeOfDay activeFromTime() {
        return TimeOfDay.of(activeFrom);
    }

    public TimeOfDay activeToTime() {
        return TimeOfDay.of(activeTo);
    }
}
