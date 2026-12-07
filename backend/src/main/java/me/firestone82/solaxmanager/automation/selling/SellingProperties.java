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
 * @param morning        the morning sale, with the battery charged from the grid at night first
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
        String guardCron,
        Morning morning
) {

    public SellingProperties {
        if (morning == null) {
            morning = Morning.DISABLED;
        }
    }

    public TimeOfDay searchFromTime() {
        return TimeOfDay.of(searchFrom);
    }

    public TimeOfDay searchToTime() {
        return TimeOfDay.of(searchTo);
    }

    /**
     * Morning arbitrage: the battery is charged from the grid in {@code chargeFrom}-{@code chargeTo}
     * and sold in the best window of {@code searchFrom}-{@code searchTo}, found the same way as
     * the evening one. Planned only when that peak reaches {@code minPrice}; nothing is bought
     * otherwise.
     *
     * @param planCron     when today's morning is planned - before the charging window
     * @param minPrice     the morning peak must reach this, Kč/kWh
     * @param chargePower  grid power for the battery while charging, W
     * @param chargeTarget charging stops once the battery has this much, %
     */
    public record Morning(
            boolean enabled,
            String planCron,
            String searchFrom,
            String searchTo,
            double minPrice,
            String chargeFrom,
            String chargeTo,
            int chargePower,
            int chargeTarget
    ) {

        public static final Morning DISABLED = new Morning(false, "0 30 0 * * *", "06:00", "10:00", 12.0,
                "01:00", "05:00", 3000, 100);

        public TimeOfDay searchFromTime() {
            return TimeOfDay.of(searchFrom);
        }

        public TimeOfDay searchToTime() {
            return TimeOfDay.of(searchTo);
        }

        public TimeOfDay chargeFromTime() {
            return TimeOfDay.of(chargeFrom);
        }

        public TimeOfDay chargeToTime() {
            return TimeOfDay.of(chargeTo);
        }
    }
}
