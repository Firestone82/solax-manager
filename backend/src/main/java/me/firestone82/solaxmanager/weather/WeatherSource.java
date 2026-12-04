package me.firestone82.solaxmanager.weather;

import java.util.List;
import java.util.Optional;

public interface WeatherSource {

    /** Hourly forecast from the current hour onwards. */
    Optional<List<WeatherHour>> fetch();

    /** Whether it can answer at all (a key and a location are set). */
    default boolean isConfigured() {
        return true;
    }
}
