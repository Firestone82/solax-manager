package me.firestone82.solaxmanager.weather;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Hourly weather quality, forward and backward.
 * <p>
 * A forecast only ever looks ahead, so every fetch overwrites the current and future hours in
 * the database and leaves the past ones alone: an hour that has passed keeps the last forecast
 * made for it. That is what the "back in time" half of the weather chart is drawn from, and it
 * survives restarts.
 */
@Service
public class WeatherService {

    private static final Logger log = LoggerFactory.getLogger(WeatherService.class);

    private static final RowMapper<WeatherHour> MAPPER = (rs, n) -> new WeatherHour(
            Instant.ofEpochMilli(rs.getLong("hour_ts")),
            rs.getDouble("quality"),
            rs.getString("weather"),
            rs.getObject("cloud_cover") == null ? null : rs.getDouble("cloud_cover"),
            rs.getObject("temperature") == null ? null : rs.getDouble("temperature"),
            rs.getString("summary"));

    private final WeatherSource source;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final boolean configured;

    private volatile Instant lastFetch = Instant.EPOCH;

    @Autowired
    public WeatherService(WeatherSource source, JdbcClient jdbc, Clock clock) {
        this.source = source;
        this.jdbc = jdbc;
        this.clock = clock;
        this.configured = source.isConfigured();
        if (!configured) {
            log.warn("Weather | weather.key and a location are not set - weather driven decisions will be skipped");
        }
    }

    @Scheduled(fixedDelayString = "${weather.cache-ttl}", initialDelayString = "PT2S")
    public void scheduledRefresh() {
        refresh();
    }

    public synchronized boolean refresh() {
        if (!configured) {
            return false;
        }

        Optional<List<WeatherHour>> forecast = source.fetch();
        if (forecast.isEmpty()) {
            return false;
        }

        Instant currentHour = clock.instant().truncatedTo(ChronoUnit.HOURS);
        long now = clock.millis();
        int stored = 0;

        for (WeatherHour hour : forecast.get()) {
            if (hour.hour().isBefore(currentHour)) {
                continue;
            }

            jdbc.sql("""
                            INSERT INTO weather_hour (hour_ts, quality, weather, cloud_cover, temperature, summary, recorded_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?)
                            ON CONFLICT(hour_ts) DO UPDATE SET quality = excluded.quality, weather = excluded.weather,
                                cloud_cover = excluded.cloud_cover, temperature = excluded.temperature,
                                summary = excluded.summary, recorded_at = excluded.recorded_at""")
                    .params(hour.hour().toEpochMilli(), hour.quality(), hour.weather(), hour.cloudCover(),
                            hour.temperature(), hour.summary(), now)
                    .update();
            stored++;
        }

        lastFetch = clock.instant();
        log.debug("Weather | stored {} forecast hours", stored);
        return true;
    }

    public boolean isConfigured() {
        return configured;
    }

    public Instant lastFetch() {
        return lastFetch;
    }

    /** Hours starting within {@code [from, to)}. */
    public List<WeatherHour> between(Instant from, Instant to) {
        return jdbc.sql("SELECT * FROM weather_hour WHERE hour_ts >= ? AND hour_ts < ? ORDER BY hour_ts")
                .params(from.truncatedTo(ChronoUnit.HOURS).toEpochMilli(), to.toEpochMilli())
                .query(MAPPER)
                .list();
    }

    /**
     * Average quality of the hours starting within {@code [from, to)}; empty when no forecast
     * covers that window.
     */
    public Optional<Double> averageQuality(Instant from, Instant to) {
        if (!configured) {
            return Optional.empty();
        }

        List<WeatherHour> hours = between(from, to);
        if (hours.isEmpty() && refresh()) {
            hours = between(from, to);
        }

        OptionalDouble average = hours.stream().mapToDouble(WeatherHour::quality).average();
        return average.isPresent() ? Optional.of(average.getAsDouble()) : Optional.empty();
    }

    public Optional<WeatherHour> at(Instant hour) {
        return jdbc.sql("SELECT * FROM weather_hour WHERE hour_ts = ?")
                .param(hour.truncatedTo(ChronoUnit.HOURS).toEpochMilli())
                .query(MAPPER)
                .optional();
    }

    public void purgeOlderThan(Instant cutoff) {
        jdbc.sql("DELETE FROM weather_hour WHERE hour_ts < ?").param(cutoff.toEpochMilli()).update();
    }
}
