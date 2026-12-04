package me.firestone82.solaxmanager.weather;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Forecasts for local development that cycle through the cases the modules care about:
 * a sunny day, a dull one, a mixed one and - in summer - an afternoon thunderstorm.
 */
public class SimulatedWeatherSource implements WeatherSource {

    private final Clock clock;

    public SimulatedWeatherSource(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Optional<List<WeatherHour>> fetch() {
        Instant start = clock.instant().truncatedTo(ChronoUnit.HOURS);
        List<WeatherHour> hours = new ArrayList<>();

        for (int i = 0; i < 48; i++) {
            Instant hour = start.plus(i, ChronoUnit.HOURS);
            hours.add(forHour(hour.atZone(clock.getZone())));
        }

        return Optional.of(hours);
    }

    static WeatherHour forHour(ZonedDateTime time) {
        int pattern = time.getDayOfYear() % 4;
        int h = time.getHour();
        boolean summer = time.getMonthValue() >= 4 && time.getMonthValue() <= 9;

        WeatherType type;
        double cloud;

        switch (pattern) {
            case 0 -> { type = WeatherType.SUNNY; cloud = 10 + (h % 3) * 5; }
            case 1 -> { type = WeatherType.OVERCAST; cloud = 90; }
            case 2 -> {
                type = h < 12 ? WeatherType.MOSTLY_SUNNY : WeatherType.MOSTLY_CLOUDY;
                cloud = h < 12 ? 25 : 70;
            }
            default -> {
                if (summer && h >= 15 && h <= 17) {
                    type = WeatherType.THUNDERSTORM;
                    cloud = 95;
                } else {
                    type = WeatherType.PARTLY_SUNNY;
                    cloud = 40;
                }
            }
        }

        return new WeatherHour(time.toInstant(), WeatherType.quality(type, cloud), type.name(), cloud,
                summer ? 22.0 : 3.0, type.label());
    }
}
