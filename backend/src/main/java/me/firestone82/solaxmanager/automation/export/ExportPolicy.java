package me.firestone82.solaxmanager.automation.export;

import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.common.TimeOfDay;
import me.firestone82.solaxmanager.gpio.SupplyState;

import java.util.List;
import java.util.function.Supplier;

/**
 * The export limit decision, free of I/O.
 * <p>
 * <b>Metered grid (HIGH):</b> below {@code close-below} exporting is not worth it - at a
 * negative price it costs money - so the limit closes to the minimum. It opens again only once
 * the price is at least {@code open-at} for {@code open-confirm-slots} quarter hours in a row,
 * so a price wobbling around the threshold does not flip the limit (and wear the inverter's
 * flash) every quarter hour. Whether export is currently "closed" is read off the inverter's
 * own limit, so the hysteresis survives a restart.
 * <p>
 * <b>Second supply (LOW):</b> export there is paid a fixed price, so the spot price does not
 * matter and the limit stays open.
 * <p>
 * <b>Midday reduction:</b> on the second supply, on a really sunny midday, the open limit is
 * lowered to {@code power.midday}, so more of the peak goes into the battery. On the metered
 * grid the export is paid the spot price and is never reduced.
 */
public final class ExportPolicy {

    public record Input(
            TimeOfDay now,
            SupplyState supply,
            Integer currentLimit,
            /* prices of the current and the following quarter hours, Kč/kWh */
            List<Double> upcomingPrices,
            Supplier<Double> middayQuality,
            boolean dischargeRunning
    ) {
    }

    /**
     * @param target limit to set, {@code null} for "leave it as it is"
     */
    public record Decision(Integer target, String title, String detail) {
    }

    private ExportPolicy() {
    }

    public static boolean isActive(ExportProperties properties, TimeOfDay now) {
        return now.compareTo(properties.activeFromTime()) >= 0 && now.compareTo(properties.activeToTime()) <= 0;
    }

    public static Decision decide(ExportProperties properties, Input in) {
        ExportProperties.Power power = properties.power();

        if (!isActive(properties, in.now())) {
            return new Decision(null, "Mimo aktivní hodiny", properties.activeFrom() + "–" + properties.activeTo());
        }

        if (in.dischargeRunning()) {
            return new Decision(power.maximum(), "Probíhá prodej - dodávka otevřená", "limit " + power.maximum() + " W");
        }

        boolean open;
        String reason;

        if (!in.supply().isMetered()) {
            open = true;
            reason = "druhá přípojka - pevná výkupní cena, na spotové ceně nezáleží";
        } else {
            if (in.upcomingPrices().isEmpty()) {
                return new Decision(null, "Cena neznámá - limit beze změny", "spotové ceny nejsou k dispozici");
            }

            double price = in.upcomingPrices().getFirst();
            ExportProperties.Price p = properties.price();
            boolean currentlyClosed = in.currentLimit() != null && in.currentLimit() <= power.minimum() + 10;

            if (currentlyClosed) {
                List<Double> window = in.upcomingPrices().subList(0, Math.min(p.openConfirmSlots(), in.upcomingPrices().size()));
                boolean confirmed = window.size() >= p.openConfirmSlots()
                        && window.stream().allMatch(value -> value >= p.openAt());
                open = confirmed;
                reason = confirmed
                        ? String.format("cena %s ≥ %s Kč/kWh po %s - otevírám", Numbers.fmt(price), Numbers.fmt(p.openAt()),
                                Numbers.quartersAccusative(p.openConfirmSlots()))
                        : String.format("cena %s, otevře se až od %s Kč/kWh po %s (hystereze)", Numbers.fmt(price), Numbers.fmt(p.openAt()),
                                Numbers.quartersAccusative(p.openConfirmSlots()));
            } else if (price < p.closeBelow()) {
                open = false;
                reason = String.format("cena %s < %s Kč/kWh - prodej se nevyplatí", Numbers.fmt(price), Numbers.fmt(p.closeBelow()));
            } else {
                open = true;
                reason = String.format("cena %s ≥ %s Kč/kWh", Numbers.fmt(price), Numbers.fmt(p.closeBelow()));
            }
        }

        if (!open) {
            return new Decision(power.minimum(), "Dodávka uzavřena", reason);
        }

        ExportProperties.Midday midday = properties.midday();
        if (midday.enabled()
                && !in.supply().isMetered()
                && in.now().compareTo(TimeOfDay.of(midday.from())) >= 0
                && in.now().compareTo(TimeOfDay.of(midday.to())) < 0) {
            Double quality = in.middayQuality().get();
            if (quality != null && quality <= midday.maxQuality()) {
                return new Decision(power.midday(), "Polední přiškrcení",
                        reason + String.format("; slunečno (kvalita %s ≤ %s) - limit %d W", Numbers.fmt(quality),
                                Numbers.fmt(midday.maxQuality()), power.midday()));
            }
        }

        return new Decision(power.maximum(), "Dodávka otevřená", reason);
    }
}
