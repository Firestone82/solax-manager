package me.firestone82.solaxmanager.weather;

import java.util.Locale;

/**
 * Meteosource weather types with the level they contribute to the forecast quality
 * (quality = level + cloud cover / 100; lower is sunnier).
 */
public enum WeatherType {

    NOT_AVAILABLE(null, 0, "nedostupné"),
    // sunny
    CLEAR(null, 0.0, "jasno"),
    SUNNY(null, 0.0, "slunečno"),
    MOSTLY_CLEAR(null, 0.75, "skoro jasno"),
    MOSTLY_SUNNY(null, 0.75, "převážně slunečno"),
    PARTLY_CLEAR(null, 1.5, "polojasno"),
    PARTLY_SUNNY(null, 1.5, "polojasno"),
    // cloudy
    MOSTLY_CLOUDY(null, 3.0, "oblačno"),
    CLOUDY(null, 3.5, "zataženo"),
    OVERCAST(null, 4.0, "zataženo"),
    OVERCAST_WITH_LOW_CLOUDS(null, 4.0, "nízká oblačnost"),
    FOG(null, 5.0, "mlha"),
    // rain
    POSSIBLE_RAIN("psbl_rain", 4.0, "možný déšť"),
    POSSIBLE_FREEZING_RAIN(null, 4.0, "možný mrznoucí déšť"),
    LIGHT_RAIN(null, 4.5, "slabý déšť"),
    RAIN(null, 4.5, "déšť"),
    FREEZING_RAIN(null, 4.5, "mrznoucí déšť"),
    RAIN_SHOWER(null, 4.5, "přeháňky"),
    // snow
    POSSIBLE_SNOW("psbl_snow", 4.0, "možné sněžení"),
    LIGHT_SNOW(null, 4.0, "slabé sněžení"),
    SNOW(null, 4.5, "sněžení"),
    SNOW_SHOWER(null, 4.5, "sněhové přeháňky"),
    // mixed
    POSSIBLE_RAIN_AND_SNOW(null, 4.0, "možný déšť se sněhem"),
    RAIN_AND_SNOW(null, 5.0, "déšť se sněhem"),
    // thunder
    THUNDERSTORM("tstorm", 10.0, "bouřka"),
    LOCAL_THUNDERSTORMS("tstorm_shower", 12.0, "místní bouřky"),
    HAIL(null, 12.0, "kroupy");

    private final String alias;
    private final double level;
    private final String label;

    WeatherType(String alias, double level, String label) {
        this.alias = alias;
        this.level = level;
        this.label = label;
    }

    public double level() {
        return level;
    }

    public String label() {
        return label;
    }

    public static WeatherType parse(String value) {
        if (value == null) {
            return NOT_AVAILABLE;
        }

        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (WeatherType type : values()) {
            if (normalized.equals(type.alias) || normalized.equals(type.name().toLowerCase(Locale.ROOT))) {
                return type;
            }
        }
        return NOT_AVAILABLE;
    }

    public static double quality(WeatherType type, Double cloudCover) {
        return type.level + (cloudCover == null ? 0 : cloudCover / 100.0);
    }
}
