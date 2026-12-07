package me.firestone82.solaxmanager.automation.selling;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public class SellingPlanRepository {

    private static final RowMapper<SellingPlan> MAPPER = (rs, n) -> new SellingPlan(
            rs.getLong("id"),
            LocalDate.parse(rs.getString("day")),
            Instant.ofEpochMilli(rs.getLong("start_ts")),
            Instant.ofEpochMilli(rs.getLong("end_ts")),
            rs.getObject("peak_ts") == null ? null : Instant.ofEpochMilli(rs.getLong("peak_ts")),
            rs.getObject("peak_price") == null ? null : rs.getDouble("peak_price"),
            rs.getObject("average_price") == null ? null : rs.getDouble("average_price"),
            rs.getInt("discharge_power"),
            rs.getObject("stop_soc") == null ? null : rs.getInt("stop_soc"),
            rs.getObject("expected_kwh") == null ? null : rs.getDouble("expected_kwh"),
            rs.getObject("expected_revenue") == null ? null : rs.getDouble("expected_revenue"),
            rs.getInt("manual") == 1,
            SellingPlan.Kind.valueOf(rs.getString("kind")),
            SellingPlan.State.valueOf(rs.getString("state")),
            rs.getString("reason"),
            Instant.ofEpochMilli(rs.getLong("created_at")),
            Instant.ofEpochMilli(rs.getLong("updated_at")));

    private final JdbcClient jdbc;
    private final Clock clock;

    public SellingPlanRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public SellingPlan insert(LocalDate day, Instant start, Instant end, Instant peakAt, Double peakPrice,
                              Double averagePrice, int dischargePower, Double expectedKwh, Double expectedRevenue,
                              boolean manual, SellingPlan.State state, String reason) {
        return insert(day, start, end, peakAt, peakPrice, averagePrice, dischargePower, null, expectedKwh, expectedRevenue,
                manual, state, reason);
    }

    public SellingPlan insert(LocalDate day, Instant start, Instant end, Instant peakAt, Double peakPrice,
                              Double averagePrice, int dischargePower, Integer stopSoc, Double expectedKwh,
                              Double expectedRevenue, boolean manual, SellingPlan.State state, String reason) {
        return insert(day, start, end, peakAt, peakPrice, averagePrice, dischargePower, stopSoc, expectedKwh, expectedRevenue,
                manual, SellingPlan.Kind.EVENING, state, reason);
    }

    public SellingPlan insert(LocalDate day, Instant start, Instant end, Instant peakAt, Double peakPrice,
                              Double averagePrice, int dischargePower, Integer stopSoc, Double expectedKwh,
                              Double expectedRevenue, boolean manual, SellingPlan.Kind kind, SellingPlan.State state,
                              String reason) {
        long now = clock.millis();
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO selling_plan (day, start_ts, end_ts, peak_ts, peak_price, average_price, discharge_power,
                            stop_soc, expected_kwh, expected_revenue, manual, kind, state, reason, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(day.toString(), start.toEpochMilli(), end.toEpochMilli(),
                        peakAt == null ? null : peakAt.toEpochMilli(), peakPrice, averagePrice, dischargePower,
                        stopSoc, expectedKwh, expectedRevenue, manual ? 1 : 0, kind.name(), state.name(), reason, now, now)
                .update(keys);
        return findById(keys.getKey().longValue()).orElseThrow();
    }

    public Optional<SellingPlan> findById(long id) {
        return jdbc.sql("SELECT * FROM selling_plan WHERE id = ?").param(id).query(MAPPER).optional();
    }

    public List<SellingPlan> forDay(LocalDate day) {
        return jdbc.sql("SELECT * FROM selling_plan WHERE day = ? ORDER BY created_at, id").param(day.toString())
                .query(MAPPER).list();
    }

    public List<SellingPlan> open() {
        return jdbc.sql("SELECT * FROM selling_plan WHERE state IN ('ARMED', 'RUNNING') ORDER BY start_ts")
                .query(MAPPER).list();
    }

    public void updateState(long id, SellingPlan.State state, String reason) {
        jdbc.sql("UPDATE selling_plan SET state = ?, reason = COALESCE(?, reason), updated_at = ? WHERE id = ?")
                .params(state.name(), reason, clock.millis(), id)
                .update();
    }
}
