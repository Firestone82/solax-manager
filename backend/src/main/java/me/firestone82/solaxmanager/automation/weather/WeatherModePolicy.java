package me.firestone82.solaxmanager.automation.weather;

import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.util.Optional;

/**
 * Decisions of the weather module, free of I/O.
 */
public final class WeatherModePolicy {

    /** @param target mode to set, {@code null} for no change */
    public record Decision(WorkMode target, String title, String detail) {
    }

    private WeatherModePolicy() {
    }

    /**
     * Forecast check: sunny window and enough battery → FEED_IN_PRIORITY, otherwise SELF_USE.
     * BACKUP (a storm or a person decided that) and MANUAL (a running session) are left alone.
     */
    public static Decision forecastCheck(WeatherModeProperties properties, WeatherModeProperties.Check check,
                                         Optional<Double> quality, int soc, WorkMode mode) {
        String window = String.format("%02d:00–%02d:59", check.from(), check.to());

        if (quality.isEmpty()) {
            return new Decision(null, "Předpověď nedostupná - beze změny", "okno " + window);
        }

        String detail = String.format("okno %s: kvalita %s (slunečno ≤ %s), baterie %d %% (potřeba %d %%), režim %s",
                window, Numbers.fmt(quality.get()), Numbers.fmt(properties.cloudyThreshold()), soc, check.minBattery(), mode.label());

        if (mode == WorkMode.BACKUP || mode == WorkMode.MANUAL) {
            return new Decision(null, "Režim " + mode.label() + " se nemění", detail);
        }

        boolean sunny = quality.get() <= properties.cloudyThreshold();

        if (sunny && soc >= check.minBattery()) {
            return new Decision(WorkMode.FEED_IN_PRIORITY, "Slunečno → Priorita dodávky", detail);
        }

        if (sunny) {
            return new Decision(WorkMode.SELF_USE, "Slunečno, ale baterie málo nabitá → Vlastní spotřeba", detail);
        }

        return new Decision(WorkMode.SELF_USE, "Zataženo → Vlastní spotřeba", detail);
    }

    /**
     * Storm check: a likely thunderstorm → BACKUP, holding the battery for an outage. A BACKUP
     * window this module opened is kept (extended) while the storm lasts and until the next hour
     * has calmed down below the clear threshold - the gap between the two thresholds keeps the
     * mode from flapping while a front passes over - and then ended (back to the base mode).
     *
     * @param stormQuality      average quality of the look-ahead window
     * @param nextHourQuality   quality of the next hour
     * @param backupSetByModule the last switch to BACKUP was made by this module
     */
    public static Decision stormCheck(WeatherModeProperties properties, Optional<Double> stormQuality,
                                      Optional<Double> nextHourQuality, WorkMode mode, boolean backupSetByModule) {
        if (stormQuality.isEmpty()) {
            return new Decision(null, "Předpověď nedostupná - bouřka nekontrolována", "");
        }

        String detail = String.format("výhled %d h: kvalita %s (bouřka > %s), režim %s", properties.stormLookAheadHours(),
                Numbers.fmt(stormQuality.get()), Numbers.fmt(properties.stormThreshold()), mode.label());

        if (mode == WorkMode.MANUAL) {
            return new Decision(null, "Běží relace v režimu MANUAL - bouřka nekontrolována", detail);
        }

        if (stormQuality.get() > properties.stormThreshold()) {
            if (mode == WorkMode.BACKUP) {
                return backupSetByModule
                        ? new Decision(WorkMode.BACKUP, "Bouřka trvá - Záloha prodloužena", detail)
                        : new Decision(null, "Bouřka - Záloha nastavená ručně trvá", detail);
            }
            return new Decision(WorkMode.BACKUP, "Hrozí bouřka → Záloha", detail);
        }

        if (mode == WorkMode.BACKUP) {
            if (!backupSetByModule) {
                return new Decision(null, "Záloha nastavená ručně - nechávám", detail);
            }

            if (nextHourQuality.isPresent() && nextHourQuality.get() < properties.stormClearThreshold()) {
                return new Decision(WorkMode.SELF_USE, "Bouřka odešla → Vlastní spotřeba",
                        detail + String.format(", příští hodina %s < %s", Numbers.fmt(nextHourQuality.get()),
                                Numbers.fmt(properties.stormClearThreshold())));
            }

            return new Decision(WorkMode.BACKUP, "Záloha prodloužena, příští hodina ještě neklesla pod "
                    + Numbers.fmt(properties.stormClearThreshold()), detail);
        }

        return new Decision(null, "Bez bouřky", detail);
    }
}
