package me.firestone82.solaxmanager.automation.selling;

import me.firestone82.solaxmanager.common.TimeOfDay;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param minPrice       nothing is sold unless the peak reaches this, Kč/kWh
 * @param priceTolerance neighbours at most this far under the peak join the window
 * @param minBattery     SOC the sale needs: sizes the window, and is checked again at its start
 *                       (automatic windows only)
 * @param reserve        SOC the discharge always stops at
 * @param dischargePower battery power during a sale, W - above the export limit on purpose,
 *                       the house is fed from the battery first
 */
@ConfigurationProperties("automation.selling")
public record SellingProperties(
        boolean enabled,
        String planCron,
        String searchFrom,
        String searchTo,
        double minPrice,
        double priceTolerance,
        int minBattery,
        int reserve,
        double batteryCapacity,
        double efficiency,
        int dischargePower,
        int minSlots,
        int maxSlots,
        String guardCron
) {

    public TimeOfDay searchFromTime() {
        return TimeOfDay.of(searchFrom);
    }

    public TimeOfDay searchToTime() {
        return TimeOfDay.of(searchTo);
    }
}
