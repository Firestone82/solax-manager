package me.firestone82.solaxmanager;

import me.firestone82.solaxmanager.automation.battery.BatteryProperties;
import me.firestone82.solaxmanager.automation.export.ExportProperties;
import me.firestone82.solaxmanager.automation.selling.SellingProperties;
import me.firestone82.solaxmanager.automation.weather.WeatherModeProperties;

import java.util.List;
import java.util.Map;

/** The default configuration from application.yml, as objects, for the policy tests. */
public final class TestProperties {

    private TestProperties() {
    }

    public static BatteryProperties battery() {
        return new BatteryProperties(true, "0 5 * * * *", 2, 15, 90, "17:00",
                new BatteryProperties.Schedule(Map.of(13, 50, 14, 70, 15, 90), Map.of(9, 50, 10, 70)),
                new BatteryProperties.Schedule(Map.of(12, 50, 13, 70, 14, 85), Map.of(10, 60, 11, 75)),
                new BatteryProperties.FeedInWeather(true, 2.2, 3));
    }

    public static ExportProperties export() {
        return new ExportProperties(true, "0 */15 * * * *", "06:00", "21:00",
                new ExportProperties.Power(3950, 20, 2000),
                new ExportProperties.Price(0.5, 0.8, 2),
                new ExportProperties.Midday(true, "12:00", "14:00", 2.2));
    }

    public static WeatherModeProperties weather() {
        return new WeatherModeProperties(true, "0 2 * * * *", 2.2, 10.0, 8.5, 2,
                new WeatherModeProperties.SeasonChecks(List.of(
                        new WeatherModeProperties.Check(7, 9, 12, 20),
                        new WeatherModeProperties.Check(9, 10, 14, 35),
                        new WeatherModeProperties.Check(11, 12, 16, 50))),
                new WeatherModeProperties.SeasonChecks(List.of(
                        new WeatherModeProperties.Check(8, 9, 12, 35))));
    }

    public static SellingProperties selling() {
        return new SellingProperties(true, "0 0 16 * * *", "16:00", "24:00", 10.0, 1.5, 50, 40,
                11.6, 0.92, 4600, 1, 16, "0 */2 * * * *",
                new SellingProperties.Morning(true, "0 30 0 * * *", "06:00", "10:00", 12.0, "01:00", "05:00", 3000, 100));
    }
}
