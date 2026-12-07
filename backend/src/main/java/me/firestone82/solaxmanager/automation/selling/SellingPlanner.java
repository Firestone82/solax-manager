package me.firestone82.solaxmanager.automation.selling;

import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.prices.PriceSlot;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Chooses the selling window - pure computation, no I/O.
 * <ol>
 *   <li><b>Peak</b>: the most expensive interval in the search window. Below the minimum price
 *       nothing is planned.</li>
 *   <li><b>Plateau</b>: grown from the peak to both sides while the neighbours stay within
 *       {@code price-tolerance} of the peak and at or above {@code min-price}.</li>
 *   <li><b>Placement</b>: the battery rarely covers the whole plateau, so a window exactly as
 *       long as the battery lasts slides along it and the most valuable position wins; on a tie
 *       the later one, so the discharge ends with the plateau rather than running dry before
 *       the peak.</li>
 * </ol>
 * The window length comes from {@code (max(min-battery, SOC) - reserve) × capacity ×
 * efficiency ÷ discharge power}. The SOC measured at planning time (afternoon, battery still
 * charging) says little about the evening, which is why the start is checked again.
 */
public final class SellingPlanner {

    private static final Duration SLOT = Duration.ofMinutes(15);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    public record Plan(
            boolean armed,
            String reason,
            Instant start,
            Instant end,
            PriceSlot peak,
            double averagePrice,
            double expectedKwh,
            double expectedRevenue
    ) {

        static Plan rejected(String reason, PriceSlot peak) {
            return new Plan(false, reason, null, null, peak, 0, 0, 0);
        }
    }

    private SellingPlanner() {
    }

    /**
     * @param slots       the price intervals of the search window, in order, all in the future
     * @param soc         battery SOC at planning time, {@code null} when unknown
     * @param exportWatts what can actually leave through the meter (the export limit), W
     */
    public static Plan plan(SellingProperties properties, List<PriceSlot> slots, Integer soc, int exportWatts, ZoneId zone) {
        return plan(properties, properties.minPrice(), slots, soc, exportWatts, zone);
    }

    /**
     * @param minPrice the peak must reach this - the evening and the morning window each have their own
     */
    public static Plan plan(SellingProperties properties, double minPrice, List<PriceSlot> slots, Integer soc,
                            int exportWatts, ZoneId zone) {
        if (slots.isEmpty()) {
            return Plan.rejected("v hledaném okně nejsou ceny", null);
        }

        // 1. peak (the later one on a tie)
        int peakIndex = 0;
        for (int i = 1; i < slots.size(); i++) {
            if (slots.get(i).price() >= slots.get(peakIndex).price()) {
                peakIndex = i;
            }
        }
        PriceSlot peak = slots.get(peakIndex);

        if (peak.price() < minPrice) {
            return Plan.rejected(String.format("špička %s Kč/kWh je pod minimem %s", Numbers.fmt(peak.price()),
                    Numbers.fmt(minPrice)), peak);
        }

        // 2. plateau
        double floor = Math.max(peak.price() - properties.priceTolerance(), minPrice);
        int left = peakIndex;
        int right = peakIndex;
        while (left > 0 && contiguous(slots.get(left - 1), slots.get(left)) && slots.get(left - 1).price() >= floor) {
            left--;
        }
        while (right < slots.size() - 1 && contiguous(slots.get(right), slots.get(right + 1)) && slots.get(right + 1).price() >= floor) {
            right++;
        }
        List<PriceSlot> plateau = slots.subList(left, right + 1);

        // 3. how long the battery lasts
        int planningSoc = Math.max(properties.minBattery(), soc == null ? properties.minBattery() : soc);
        double energyKwh = Math.max(0, planningSoc - properties.reserve()) / 100.0
                * properties.batteryCapacity() * properties.efficiency();
        int covered = slotsCoveredBy(energyKwh, properties.dischargePower());

        if (covered < properties.minSlots()) {
            return Plan.rejected(String.format("baterie %d %% vystačí jen na %s při %d W (minimum %d)",
                    planningSoc, Numbers.quartersAccusative(covered), properties.dischargePower(), properties.minSlots()), peak);
        }

        int length = Math.min(Math.min(covered, properties.maxSlots()), plateau.size());

        // 4. best placement, later wins on a tie
        int bestStart = 0;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (int start = 0; start + length <= plateau.size(); start++) {
            double value = 0;
            for (int i = start; i < start + length; i++) {
                value += plateau.get(i).price();
            }
            if (value >= bestValue) {
                bestValue = value;
                bestStart = start;
            }
        }

        List<PriceSlot> window = plateau.subList(bestStart, bestStart + length);
        double average = bestValue / length;
        double soldKw = Math.min(exportWatts, properties.dischargePower()) / 1000.0;
        double hours = length * SLOT.toMinutes() / 60.0;
        double expectedKwh = Math.min(soldKw * hours, energyKwh);
        double revenue = expectedKwh * average;

        String reason = String.format("špička %s Kč/kWh v %s, plató %s, baterie %d %% → %s kWh nad rezervou %d %%, "
                        + "okno %s, průměr %s Kč/kWh, odhad %s kWh / %s Kč",
                Numbers.fmt(peak.price()), HH_MM.format(peak.start().atZone(zone)), Numbers.quarters(plateau.size()), planningSoc,
                Numbers.fmt(energyKwh), properties.reserve(), Numbers.quarters(length), Numbers.fmt(average), Numbers.fmt(expectedKwh),
                Numbers.fmt(revenue));

        return new Plan(true, reason, window.getFirst().start(), window.getLast().end(), peak, average, expectedKwh, revenue);
    }

    public static int slotsCoveredBy(double energyKwh, int watts) {
        if (watts <= 0) {
            return 0;
        }
        double kwhPerSlot = watts / 1000.0 * SLOT.toMinutes() / 60.0;
        return (int) Math.floor(energyKwh / kwhPerSlot + 1e-9);
    }

    private static boolean contiguous(PriceSlot a, PriceSlot b) {
        return a.end().equals(b.start());
    }
}
