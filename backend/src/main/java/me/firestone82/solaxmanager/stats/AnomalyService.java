package me.firestone82.solaxmanager.stats;

import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.inverter.control.RemoteSessionRepository;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.stats.AnomalyDetector.Busy;
import me.firestone82.solaxmanager.stats.AnomalyDetector.Point;
import me.firestone82.solaxmanager.stats.AnomalyDetector.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks the recorded days for odd behaviour of the battery ({@link AnomalyDetector}). A
 * finished day is checked once and kept; today is checked on request, again only when a new
 * sample has come.
 */
@Service
public class AnomalyService {

    private static final Logger log = LoggerFactory.getLogger(AnomalyService.class);

    /**
     * Past days checked by one run of the job. It shares the scheduler's thread with the
     * automation, so the days recorded before an update are caught up with a month at a time.
     */
    static final int DAYS_PER_RUN = 31;

    /** Days this recent are logged anomaly by anomaly; older ones (caught up with) in a line. */
    private static final int LOG_DAYS = 2;

    private static final RowMapper<Anomaly> MAPPER = (rs, n) -> new Anomaly(
            LocalDate.parse(rs.getString("day")),
            Anomaly.Kind.valueOf(rs.getString("kind")),
            Anomaly.Severity.valueOf(rs.getString("severity")),
            Instant.ofEpochMilli(rs.getLong("start_ts")),
            Instant.ofEpochMilli(rs.getLong("end_ts")),
            rs.getString("title"),
            rs.getString("detail"));

    /**
     * The battery capacity a day's charging and discharging implied, kWh per 100 % of charge;
     * {@code null} when the battery moved too little to tell.
     */
    public record BatteryDay(LocalDate day, Double chargeCapacity, Double dischargeCapacity) {
    }

    private record Today(LocalDate day, long lastSample, Result result) {
    }

    private final AnomalyProperties properties;
    private final RemoteSessionRepository sessions;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final AnomalyDetector detector;

    private volatile Today today;

    public AnomalyService(AnomalyProperties properties, RemoteSessionRepository sessions, JdbcClient jdbc, Clock clock) {
        this.properties = properties;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.clock = clock;
        this.detector = new AnomalyDetector(properties, clock.getZone());
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    public double batteryCapacity() {
        return properties.batteryCapacity();
    }

    /** Just after midnight for the day that ended, and every ten minutes to catch up with older ones. */
    @Scheduled(cron = "0 1/10 * * * *", zone = "${app.zone}")
    public void checkPastDays() {
        if (!properties.enabled()) {
            return;
        }
        try {
            checkPastDays(DAYS_PER_RUN);
        } catch (Exception e) {
            log.warn("Checks | checking past days failed: {}", e.getMessage());
        }
    }

    /** Checks up to {@code limit} finished days not checked yet, the newest first; returns how many it did. */
    synchronized int checkPastDays(int limit) {
        LocalDate yesterday = LocalDate.now(clock).minusDays(1);
        Long first = jdbc.sql("SELECT MIN(ts) FROM inverter_sample").query(Long.class).optional().orElse(null);
        if (first == null) {
            return 0;
        }
        LocalDate firstDay = Instant.ofEpochMilli(first).atZone(clock.getZone()).toLocalDate();
        Set<LocalDate> checked = new HashSet<>(jdbc.sql("SELECT day FROM battery_day WHERE day >= ?")
                .param(firstDay.toString())
                .query((rs, n) -> LocalDate.parse(rs.getString("day")))
                .list());

        int done = 0;
        for (LocalDate day = yesterday; !day.isBefore(firstDay) && done < limit; day = day.minusDays(1)) {
            if (checked.contains(day)) {
                continue;
            }
            store(day, check(day));
            done++;
        }
        return done;
    }

    private void store(LocalDate day, Result result) {
        jdbc.sql("DELETE FROM anomaly WHERE day = ?").param(day.toString()).update();
        for (Anomaly a : result.anomalies()) {
            jdbc.sql("""
                            INSERT INTO anomaly (day, kind, severity, start_ts, end_ts, title, detail)
                            VALUES (?, ?, ?, ?, ?, ?, ?)""")
                    .params(day.toString(), a.kind().name(), a.severity().name(), a.start().toEpochMilli(),
                            a.end().toEpochMilli(), a.title(), a.detail())
                    .update();
        }
        // written last: a day interrupted halfway is checked again
        jdbc.sql("""
                        INSERT OR REPLACE INTO battery_day (day, charge_capacity, discharge_capacity, checked_at)
                        VALUES (?, ?, ?, ?)""")
                .params(day.toString(), result.chargeCapacity(), result.dischargeCapacity(), clock.millis())
                .update();

        if (day.isBefore(LocalDate.now(clock).minusDays(LOG_DAYS))) {
            if (!result.anomalies().isEmpty()) {
                log.info("Checks | {}: {} odd thing(s) about the battery", day, result.anomalies().size());
            }
            return;
        }
        for (Anomaly a : result.anomalies()) {
            log.warn("Checks | {} {} | {} - {}", day, a.severity(), a.title(), a.detail());
        }
    }

    /** Checks a day from its samples, as far as they go. */
    Result check(LocalDate day) {
        Instant from = day.atStartOfDay(clock.getZone()).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(clock.getZone()).toInstant();
        List<Point> points = jdbc.sql("""
                        SELECT ts, battery_soc, battery_power, battery_temperature, grid_power, work_mode, remote_control
                        FROM inverter_sample WHERE ts >= ? AND ts < ? ORDER BY ts""")
                .params(from.toEpochMilli(), to.toEpochMilli())
                .query((rs, n) -> {
                    String mode = rs.getString("work_mode");
                    return new Point(
                            Instant.ofEpochMilli(rs.getLong("ts")),
                            rs.getObject("battery_soc") == null ? null : rs.getInt("battery_soc"),
                            doubleOrNull(rs.getObject("battery_power")),
                            doubleOrNull(rs.getObject("battery_temperature")),
                            doubleOrNull(rs.getObject("grid_power")),
                            mode == null ? null : WorkMode.valueOf(mode),
                            rs.getObject("remote_control") == null ? null : rs.getInt("remote_control") == 1);
                })
                .list();

        Instant now = clock.instant();
        List<Busy> busy = sessions.overlapping(from, to).stream()
                .map(s -> new Busy(s.startedAt(), until(s, now.isBefore(to) ? now : to)))
                .toList();
        return detector.check(day, points, busy);
    }

    private static Instant until(RemoteSession session, Instant open) {
        return session.endedAt() != null ? session.endedAt() : session.endsAt() != null ? session.endsAt() : open;
    }

    private static Double doubleOrNull(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    /** Today so far, checked again only when there is a new sample. */
    private Result today() {
        LocalDate day = LocalDate.now(clock);
        long last = jdbc.sql("SELECT MAX(ts) FROM inverter_sample WHERE ts >= ?")
                .param(day.atStartOfDay(clock.getZone()).toInstant().toEpochMilli())
                .query(Long.class).optional().orElse(0L);
        Today cached = today;
        if (cached != null && cached.day().equals(day) && cached.lastSample() == last) {
            return cached.result();
        }
        Result result = check(day);
        today = new Today(day, last, result);
        return result;
    }

    // ------------------------------------------------------------------ queries

    /** What was found from {@code from} to {@code to}, today so far included, oldest first. */
    public List<Anomaly> between(LocalDate from, LocalDate to) {
        if (!properties.enabled()) {
            return List.of();
        }
        List<Anomaly> found = new ArrayList<>(jdbc.sql("SELECT * FROM anomaly WHERE day >= ? AND day <= ? ORDER BY start_ts")
                .params(from.toString(), to.toString())
                .query(MAPPER)
                .list());
        LocalDate now = LocalDate.now(clock);
        if (!from.isAfter(now) && !to.isBefore(now)) {
            found.addAll(today().anomalies());
        }
        return found;
    }

    /** The capacity each checked day implied, today so far included. */
    public List<BatteryDay> capacities(LocalDate from, LocalDate to) {
        if (!properties.enabled()) {
            return List.of();
        }
        List<BatteryDay> days = new ArrayList<>(jdbc.sql("""
                        SELECT day, charge_capacity, discharge_capacity FROM battery_day
                        WHERE day >= ? AND day <= ? ORDER BY day""")
                .params(from.toString(), to.toString())
                .query((rs, n) -> new BatteryDay(LocalDate.parse(rs.getString("day")),
                        doubleOrNull(rs.getObject("charge_capacity")), doubleOrNull(rs.getObject("discharge_capacity"))))
                .list());
        LocalDate now = LocalDate.now(clock);
        if (!from.isAfter(now) && !to.isBefore(now)) {
            Result result = today();
            days.add(new BatteryDay(now, result.chargeCapacity(), result.dischargeCapacity()));
        }
        return days;
    }
}
