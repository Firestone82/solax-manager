package me.firestone82.solaxmanager.stats;

import java.time.LocalDate;

/**
 * Totals of one day. Energies in kWh, money in CZK at the spot price (the second supply at its
 * fixed price); distribution fees are not included.
 */
public record DailyStats(
        LocalDate day,
        double yieldKwh,
        double exportKwh,
        double importKwh,
        double chargedKwh,
        double dischargedKwh,
        double exportMeteredKwh,
        double exportSecondKwh,
        double exportRevenue,
        double importCost,
        double soldKwh,
        double soldRevenue,
        Integer minSoc,
        Integer maxSoc
) {

    public static DailyStats empty(LocalDate day) {
        return new DailyStats(day, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null);
    }

    /** Share of the production used in the house (not exported), 0..1. */
    public double selfConsumption() {
        return yieldKwh <= 0 ? 0 : Math.max(0, Math.min(1, (yieldKwh - exportKwh) / yieldKwh));
    }
}
