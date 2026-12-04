package me.firestone82.solaxmanager.automation.weather;

import me.firestone82.solaxmanager.season.Season;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * @param cloudyThreshold      at or below this a window counts as sunny
 * @param stormThreshold       above this a thunderstorm is likely
 * @param stormClearThreshold  BACKUP set by this module is left once the next hour is below this
 * @param stormLookAheadHours  how far ahead the storm check looks
 */
@ConfigurationProperties("automation.weather")
public record WeatherModeProperties(
        boolean enabled,
        String cron,
        double cloudyThreshold,
        double stormThreshold,
        double stormClearThreshold,
        int stormLookAheadHours,
        SeasonChecks summer,
        SeasonChecks winter
) {

    public record SeasonChecks(List<Check> checks) {
    }

    /**
     * @param at         hour the check runs
     * @param from       first hour of the window looked at
     * @param to         last hour of the window (inclusive)
     * @param minBattery SOC needed before FEED_IN_PRIORITY is worth it
     */
    public record Check(int at, int from, int to, int minBattery) {
    }

    public List<Check> checks(Season season) {
        return season == Season.SUMMER ? summer.checks() : winter.checks();
    }
}
