package me.firestone82.solaxmanager.prices;

import java.time.Instant;

/**
 * One market interval.
 *
 * @param price    Kč/kWh
 * @param priceEur EUR/kWh, when published
 * @param level    the API's own cheap/medium/expensive label
 */
public record PriceSlot(Instant start, Instant end, double price, Double priceEur, String level) {

    public boolean contains(Instant moment) {
        return !moment.isBefore(start) && moment.isBefore(end);
    }
}
