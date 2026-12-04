package me.firestone82.solaxmanager.automation.battery;

import me.firestone82.solaxmanager.season.Season;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * @param tolerance       a battery this far under a checkpoint still counts as on schedule
 * @param weekendIncrease added to the self-use targets at weekends and on public holidays
 * @param targetCap       no target is ever higher than this
 * @param feedInWindowEnd a feed-in window opened by the guard lasts until the next self-use
 *                        checkpoint; after the last one of the day, until this time
 */
@ConfigurationProperties("automation.battery")
public record BatteryProperties(
        boolean enabled,
        String cron,
        int tolerance,
        int weekendIncrease,
        int targetCap,
        String feedInWindowEnd,
        Schedule summer,
        Schedule winter,
        FeedInWeather feedInWeather
) {

    /**
     * @param selfUseThresholds hour -> SOC the battery should have by then; behind it in
     *                          FEED_IN_PRIORITY the guard drops back to SELF_USE
     * @param feedInThresholds  hour -> SOC at or above which SELF_USE switches to FEED_IN_PRIORITY
     */
    public record Schedule(Map<Integer, Integer> selfUseThresholds, Map<Integer, Integer> feedInThresholds) {
    }

    /**
     * @param maxQuality     at or below this the coming hours count as sunny
     * @param lookAheadHours how far ahead the check looks
     */
    public record FeedInWeather(boolean enabled, double maxQuality, int lookAheadHours) {
    }

    public Schedule schedule(Season season) {
        return season == Season.SUMMER ? summer : winter;
    }
}
