package me.firestone82.solaxmanager.prices;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Plausible prices for local development: cheap nights, a midday dip that goes negative on
 * summer days, and an evening peak whose height changes from day to day - some days worth
 * selling into, some not.
 */
public class SimulatedPriceSource implements PriceSource {

    private final Clock clock;

    public SimulatedPriceSource(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Optional<RawPrices> fetch() {
        LocalDate today = LocalDate.now(clock);
        boolean afternoon = clock.instant().atZone(clock.getZone()).getHour() >= 13;
        return Optional.of(new RawPrices(day(today), afternoon ? day(today.plusDays(1)) : List.of()));
    }

    static List<RawSlot> day(LocalDate date) {
        List<RawSlot> slots = new ArrayList<>();
        int seed = date.getDayOfYear();
        boolean summer = date.getMonthValue() >= 4 && date.getMonthValue() <= 9;
        double peak = 6.5 + (seed % 5) * 1.2;            // 6.5 .. 11.3 Kč/kWh
        double dip = summer ? -0.6 + (seed % 3) * 0.4 : 1.8;

        for (int i = 0; i < 96; i++) {
            double hour = i / 4.0;
            double base = 2.6 + 0.6 * Math.sin(seed + hour / 2);
            double morning = 1.6 * Math.exp(-Math.pow(hour - 8, 2) / 2);
            double evening = (peak - 2.6) * Math.exp(-Math.pow(hour - 19.5, 2) / 3.2);
            double midday = (dip - 2.6) * Math.exp(-Math.pow(hour - 13, 2) / 4);
            double price = base + morning + evening + midday;
            String level = price < 1.5 ? "low" : price > 6 ? "high" : "medium";
            slots.add(new RawSlot(i / 4, (i % 4) * 15, Math.round(price * 1000), price / 25 * 1000, level));
        }

        return slots;
    }
}
