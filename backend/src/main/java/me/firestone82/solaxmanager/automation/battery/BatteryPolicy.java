package me.firestone82.solaxmanager.automation.battery;

import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.season.Season;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * The battery guard's decision, free of any I/O so it can be tested hour by hour.
 * <p>
 * Each checkpoint acts only in "its" mode: a self-use checkpoint only moves FEED_IN_PRIORITY
 * back to SELF_USE, a feed-in checkpoint only moves SELF_USE to FEED_IN_PRIORITY. BACKUP and
 * MANUAL are never touched.
 */
public final class BatteryPolicy {

    public enum Action {NONE, TO_SELF_USE, TO_FEED_IN}

    public record Decision(Action action, String title, String detail) {

        static Decision none(String title, String detail) {
            return new Decision(Action.NONE, title, detail);
        }
    }

    private BatteryPolicy() {
    }

    /** Whether the given hour is a checkpoint at all in this season. */
    public static boolean isCheckpoint(BatteryProperties properties, Season season, int hour) {
        BatteryProperties.Schedule schedule = properties.schedule(season);
        return schedule.selfUseThresholds().containsKey(hour) || schedule.feedInThresholds().containsKey(hour);
    }

    /** Self-use target at a checkpoint: base + weekend increase, never above the cap. */
    public static int selfUseTarget(BatteryProperties properties, int base, boolean dayOff) {
        return Math.min(base + (dayOff ? properties.weekendIncrease() : 0), properties.targetCap());
    }

    public static int feedInTarget(BatteryProperties properties, int base) {
        return Math.min(base, properties.targetCap());
    }

    /**
     * @param forecastQuality average forecast quality of the next {@code look-ahead-hours};
     *                        asked only when a feed-in checkpoint would otherwise switch
     */
    public static Decision decide(BatteryProperties properties, Season season, int hour, boolean dayOff,
                                  int soc, WorkMode mode, Supplier<Optional<Double>> forecastQuality) {
        BatteryProperties.Schedule schedule = properties.schedule(season);
        String seasonLabel = season == Season.SUMMER ? "léto" : "zima";

        Integer selfUseBase = schedule.selfUseThresholds().get(hour);
        if (selfUseBase != null) {
            int target = selfUseTarget(properties, selfUseBase, dayOff);
            String detail = String.format("baterie %d %%, cíl %d %% (%s%s, tolerance %d %%), režim %s",
                    soc, target, seasonLabel, dayOff ? ", víkend/svátek" : "", properties.tolerance(), mode.label());

            if (mode == WorkMode.FEED_IN_PRIORITY) {
                if (soc < target - properties.tolerance()) {
                    return new Decision(Action.TO_SELF_USE, "Baterie pozadu za plánem → Vlastní spotřeba", detail);
                }
                return Decision.none("Baterie podle plánu", detail);
            }

            if (schedule.feedInThresholds().get(hour) == null) {
                return Decision.none("Kontrolní bod nejedná v režimu " + mode.label(), detail);
            }
        }

        Integer feedInBase = schedule.feedInThresholds().get(hour);
        if (feedInBase != null) {
            int target = feedInTarget(properties, feedInBase);
            String detail = String.format("baterie %d %%, práh %d %% (%s, tolerance %d %%), režim %s",
                    soc, target, seasonLabel, properties.tolerance(), mode.label());

            if (mode != WorkMode.SELF_USE) {
                return Decision.none("Kontrolní bod nejedná v režimu " + mode.label(), detail);
            }

            if (soc < target - properties.tolerance()) {
                return Decision.none("Baterie ještě není napřed", detail);
            }

            BatteryProperties.FeedInWeather weather = properties.feedInWeather();
            if (!weather.enabled()) {
                return new Decision(Action.TO_FEED_IN, "Baterie napřed → Priorita dodávky", detail);
            }

            Optional<Double> quality = forecastQuality.get();
            if (quality.isEmpty()) {
                return Decision.none("Baterie napřed, ale předpověď není k dispozici - beze změny", detail);
            }

            String weatherDetail = detail + String.format(", předpověď na %d h: %s (slunečno ≤ %s)",
                    weather.lookAheadHours(), Numbers.fmt(quality.get()), Numbers.fmt(weather.maxQuality()));

            if (quality.get() <= weather.maxQuality()) {
                return new Decision(Action.TO_FEED_IN, "Baterie napřed a slunečno → Priorita dodávky", weatherDetail);
            }

            return Decision.none("Baterie napřed, ale zataženo - zůstává Vlastní spotřeba", weatherDetail);
        }

        return Decision.none("Není kontrolní bod", "hodina " + hour);
    }
}
