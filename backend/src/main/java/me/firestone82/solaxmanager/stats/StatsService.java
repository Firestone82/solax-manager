package me.firestone82.solaxmanager.stats;

import me.firestone82.solaxmanager.gpio.SupplyService;
import me.firestone82.solaxmanager.gpio.SupplyState;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.inverter.model.InverterSnapshot;
import me.firestone82.solaxmanager.prices.PriceService;
import me.firestone82.solaxmanager.prices.PriceSlot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Records an inverter sample every {@code stats.sample-interval} and keeps the daily totals.
 * <p>
 * Energies come from the inverter's own daily counters when the cloud reports them (exact),
 * otherwise from integrating the power between samples. Money is the exported energy of each
 * sample interval times the price of that moment: the spot price on the metered grid, the
 * fixed price on the second supply.
 */
@Service
public class StatsService {

    private static final Logger log = LoggerFactory.getLogger(StatsService.class);

    /** Longer gaps between samples are not integrated over. */
    private static final Duration MAX_GAP = Duration.ofMinutes(30);

    private static final RowMapper<DailyStats> MAPPER = (rs, n) -> new DailyStats(
            LocalDate.parse(rs.getString("day")),
            rs.getDouble("yield_kwh"),
            rs.getDouble("export_kwh"),
            rs.getDouble("import_kwh"),
            rs.getDouble("charged_kwh"),
            rs.getDouble("discharged_kwh"),
            rs.getDouble("export_metered_kwh"),
            rs.getDouble("export_second_kwh"),
            rs.getDouble("export_revenue"),
            rs.getDouble("import_cost"),
            rs.getDouble("sold_kwh"),
            rs.getDouble("sold_revenue"),
            rs.getObject("min_soc") == null ? null : rs.getInt("min_soc"),
            rs.getObject("max_soc") == null ? null : rs.getInt("max_soc"));

    private final InverterService inverter;
    private final SupplyService supply;
    private final PriceService prices;
    private final RemoteControlService remote;
    private final JdbcClient jdbc;
    private final Clock clock;

    private InverterSnapshot previous;

    public StatsService(InverterService inverter, SupplyService supply, PriceService prices, RemoteControlService remote,
                        JdbcClient jdbc, Clock clock) {
        this.inverter = inverter;
        this.supply = supply;
        this.prices = prices;
        this.remote = remote;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${stats.sample-interval}", initialDelayString = "PT10S")
    public void sample() {
        try {
            InverterSnapshot snapshot = inverter.snapshot();
            if (snapshot.isEmpty()) {
                return;
            }
            record(snapshot);
        } catch (Exception e) {
            log.warn("Stats | sample failed: {}", e.getMessage());
        }
    }

    synchronized void record(InverterSnapshot current) {
        SupplyState supplyState = supply.current();
        Instant ts = clock.instant();

        jdbc.sql("""
                        INSERT OR REPLACE INTO inverter_sample (ts, source, battery_soc, battery_soh, battery_power, battery_temperature,
                            pv_power, grid_power, load_power, inverter_power, inverter_temperature, work_mode, export_limit,
                            remote_control, device_status, daily_yield, daily_export, daily_import, daily_charged,
                            daily_discharged, metered_grid)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(ts.toEpochMilli(),
                        current.modbus() && current.cloud() ? "MODBUS+CLOUD" : current.modbus() ? "MODBUS" : "CLOUD",
                        current.batterySoc(), current.batterySoh(), current.batteryPower(), current.batteryTemperature(),
                        current.pvPower(), current.gridPower(), current.loadPower(), current.inverterPower(),
                        current.inverterTemperature(), current.workMode() == null ? null : current.workMode().name(),
                        current.exportLimit(), current.remoteControl() == null ? null : (current.remoteControl() ? 1 : 0),
                        current.deviceStatus(), current.dailyYield(), current.dailyExport(), current.dailyImport(),
                        current.dailyCharged(), current.dailyDischarged(), supplyState.isMetered() ? 1 : 0)
                .update();

        accumulate(ts, previous, current, supplyState);
        previous = current;
    }

    private void accumulate(Instant ts, InverterSnapshot prev, InverterSnapshot cur, SupplyState supplyState) {
        LocalDate day = ts.atZone(clock.getZone()).toLocalDate();
        DailyStats stats = forDay(day).orElse(DailyStats.empty(day));

        boolean sameDay = prev != null && prev.readAt().atZone(clock.getZone()).toLocalDate().equals(day);
        double hours = prev == null ? 0 : Duration.between(prev.readAt(), cur.readAt()).toMillis() / 3_600_000.0;
        boolean integrate = sameDay && hours > 0 && hours <= MAX_GAP.toMinutes() / 60.0;

        double exportDelta = delta(sameDay, prev == null ? null : prev.dailyExport(), cur.dailyExport(),
                integrate ? positive(cur.gridPower()) * hours / 1000 : 0);
        double importDelta = delta(sameDay, prev == null ? null : prev.dailyImport(), cur.dailyImport(),
                integrate ? positive(cur.gridPower() == null ? null : -cur.gridPower()) * hours / 1000 : 0);

        double yield = total(stats.yieldKwh(), cur.dailyYield(), integrate ? positive(cur.pvPower()) * hours / 1000 : 0);
        double exported = total(stats.exportKwh(), cur.dailyExport(), exportDelta);
        double imported = total(stats.importKwh(), cur.dailyImport(), importDelta);
        double charged = total(stats.chargedKwh(), cur.dailyCharged(), integrate ? positive(cur.batteryPower()) * hours / 1000 : 0);
        double discharged = total(stats.dischargedKwh(), cur.dailyDischarged(),
                integrate ? positive(cur.batteryPower() == null ? null : -cur.batteryPower()) * hours / 1000 : 0);

        Optional<PriceSlot> slot = prices.at(ts);
        double spot = slot.map(PriceSlot::price).orElse(0.0);
        double exportPrice = supplyState.isMetered() ? spot : prices.secondSupplyPrice();

        boolean selling = remote.active()
                .filter(session -> Origin.SELLING.equals(session.origin()))
                .map(RemoteSession::isDischarge)
                .orElse(false);

        Integer soc = cur.batterySoc();

        jdbc.sql("""
                        INSERT INTO daily_stats (day, yield_kwh, export_kwh, import_kwh, charged_kwh, discharged_kwh,
                            export_metered_kwh, export_second_kwh, export_revenue, import_cost, sold_kwh, sold_revenue,
                            min_soc, max_soc, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(day) DO UPDATE SET yield_kwh = excluded.yield_kwh, export_kwh = excluded.export_kwh,
                            import_kwh = excluded.import_kwh, charged_kwh = excluded.charged_kwh,
                            discharged_kwh = excluded.discharged_kwh, export_metered_kwh = excluded.export_metered_kwh,
                            export_second_kwh = excluded.export_second_kwh, export_revenue = excluded.export_revenue,
                            import_cost = excluded.import_cost, sold_kwh = excluded.sold_kwh,
                            sold_revenue = excluded.sold_revenue, min_soc = excluded.min_soc, max_soc = excluded.max_soc,
                            updated_at = excluded.updated_at""")
                .params(day.toString(), yield, exported, imported, charged, discharged,
                        stats.exportMeteredKwh() + (supplyState.isMetered() ? exportDelta : 0),
                        stats.exportSecondKwh() + (supplyState.isMetered() ? 0 : exportDelta),
                        stats.exportRevenue() + exportDelta * exportPrice,
                        stats.importCost() + importDelta * spot,
                        stats.soldKwh() + (selling ? exportDelta : 0),
                        stats.soldRevenue() + (selling ? exportDelta * spot : 0),
                        soc == null ? stats.minSoc() : stats.minSoc() == null ? soc : Math.min(stats.minSoc(), soc),
                        soc == null ? stats.maxSoc() : stats.maxSoc() == null ? soc : Math.max(stats.maxSoc(), soc),
                        clock.millis())
                .update();
    }

    /** Energy of this interval from a daily counter, or the integrated fallback. */
    private static double delta(boolean sameDay, Double previous, Double current, double integrated) {
        if (sameDay && previous != null && current != null && current >= previous) {
            return current - previous;
        }
        return integrated;
    }

    /** Daily total: the inverter's counter when reported, otherwise the running sum. */
    private static double total(double stored, Double counter, double integrated) {
        if (counter != null) {
            return Math.max(stored, counter);
        }
        return stored + integrated;
    }

    private static double positive(Double value) {
        return value == null ? 0 : Math.max(0, value);
    }

    // ------------------------------------------------------------------ queries

    public Optional<DailyStats> forDay(LocalDate day) {
        return jdbc.sql("SELECT * FROM daily_stats WHERE day = ?").param(day.toString()).query(MAPPER).optional();
    }

    public List<DailyStats> between(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT * FROM daily_stats WHERE day >= ? AND day <= ? ORDER BY day")
                .params(from.toString(), to.toString())
                .query(MAPPER)
                .list();
    }

    public record Sample(Instant ts, Integer soc, Double pv, Double grid, Double load, Double battery) {
    }

    /** Samples of a period, thinned to at most {@code maxPoints}. */
    public List<Sample> samples(Instant from, Instant to, int maxPoints) {
        long count = jdbc.sql("SELECT COUNT(*) FROM inverter_sample WHERE ts >= ? AND ts < ?")
                .params(from.toEpochMilli(), to.toEpochMilli()).query(Long.class).single();
        long step = Math.max(1, (count + maxPoints - 1) / Math.max(1, maxPoints));

        return jdbc.sql("""
                        SELECT ts, battery_soc, pv_power, grid_power, load_power, battery_power FROM (
                            SELECT *, ROW_NUMBER() OVER (ORDER BY ts) AS rn FROM inverter_sample WHERE ts >= ? AND ts < ?
                        ) WHERE (rn - 1) % ? = 0 ORDER BY ts""")
                .params(from.toEpochMilli(), to.toEpochMilli(), step)
                .query((rs, n) -> new Sample(
                        Instant.ofEpochMilli(rs.getLong("ts")),
                        rs.getObject("battery_soc") == null ? null : rs.getInt("battery_soc"),
                        rs.getObject("pv_power") == null ? null : rs.getDouble("pv_power"),
                        rs.getObject("grid_power") == null ? null : rs.getDouble("grid_power"),
                        rs.getObject("load_power") == null ? null : rs.getDouble("load_power"),
                        rs.getObject("battery_power") == null ? null : rs.getDouble("battery_power")))
                .list();
    }

    /**
     * A stored reading as it was at a moment: the last sample at or before it, else the first
     * one after it, either no further than {@code tolerance} away.
     *
     * @param metered which supply the house was on when the sample was taken
     */
    public record StoredSample(InverterSnapshot snapshot, Boolean metered) {
    }

    public Optional<StoredSample> sampleAt(Instant moment, Duration tolerance) {
        long at = moment.toEpochMilli();
        long slack = tolerance.toMillis();
        return jdbc.sql("""
                        SELECT * FROM (
                            SELECT * FROM (SELECT * FROM inverter_sample WHERE ts <= ? AND ts >= ? ORDER BY ts DESC LIMIT 1)
                            UNION ALL
                            SELECT * FROM (SELECT * FROM inverter_sample WHERE ts > ? AND ts <= ? ORDER BY ts LIMIT 1)
                        ) ORDER BY CASE WHEN ts <= ? THEN 0 ELSE 1 END LIMIT 1""")
                .params(at, at - slack, at, at + slack, at)
                .query((rs, n) -> {
                    String source = rs.getString("source");
                    String mode = rs.getString("work_mode");
                    InverterSnapshot snapshot = new InverterSnapshot(
                            Instant.ofEpochMilli(rs.getLong("ts")),
                            source != null && source.contains("MODBUS"),
                            source != null && source.contains("CLOUD"),
                            rs.getObject("battery_soc") == null ? null : rs.getInt("battery_soc"),
                            doubleOrNull(rs, "battery_soh"),
                            doubleOrNull(rs, "battery_power"),
                            doubleOrNull(rs, "battery_temperature"),
                            doubleOrNull(rs, "pv_power"),
                            doubleOrNull(rs, "grid_power"),
                            doubleOrNull(rs, "load_power"),
                            doubleOrNull(rs, "inverter_power"),
                            doubleOrNull(rs, "inverter_temperature"),
                            mode == null ? null : me.firestone82.solaxmanager.inverter.model.WorkMode.valueOf(mode),
                            rs.getObject("export_limit") == null ? null : rs.getInt("export_limit"),
                            rs.getObject("remote_control") == null ? null : rs.getInt("remote_control") == 1,
                            rs.getObject("device_status") == null ? null : rs.getInt("device_status"),
                            doubleOrNull(rs, "daily_yield"),
                            doubleOrNull(rs, "daily_export"),
                            doubleOrNull(rs, "daily_import"),
                            doubleOrNull(rs, "daily_charged"),
                            doubleOrNull(rs, "daily_discharged"),
                            null);
                    Boolean metered = rs.getObject("metered_grid") == null ? null : rs.getInt("metered_grid") == 1;
                    return new StoredSample(snapshot, metered);
                })
                .optional();
    }

    /** The last stored reading of a period - for a past day, how the day ended. */
    public Optional<StoredSample> lastSampleBetween(Instant from, Instant to) {
        return jdbc.sql("SELECT MAX(ts) FROM inverter_sample WHERE ts >= ? AND ts <= ?")
                .params(from.toEpochMilli(), to.toEpochMilli())
                .query(Long.class).optional()
                .flatMap(ts -> sampleAt(Instant.ofEpochMilli(ts), Duration.ZERO));
    }

    private static Double doubleOrNull(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Object value = rs.getObject(column);
        return value == null ? null : ((Number) value).doubleValue();
    }

    /** The first and the last day anything was recorded, for the dashboard's history picker. */
    public Optional<LocalDate> firstSampleDay() {
        return jdbc.sql("SELECT MIN(ts) FROM inverter_sample").query(Long.class).optional()
                .map(ts -> Instant.ofEpochMilli(ts).atZone(clock.getZone()).toLocalDate());
    }

    public void purgeSamplesOlderThan(Instant cutoff) {
        jdbc.sql("DELETE FROM inverter_sample WHERE ts < ?").param(cutoff.toEpochMilli()).update();
    }
}
