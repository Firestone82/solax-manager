package me.firestone82.solaxmanager.automation.charging;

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
public class ChargingPlanRepository {

    private static final RowMapper<ChargingPlan> MAPPER = (rs, n) -> new ChargingPlan(
            rs.getLong("id"),
            LocalDate.parse(rs.getString("day")),
            Instant.ofEpochMilli(rs.getLong("start_ts")),
            Instant.ofEpochMilli(rs.getLong("end_ts")),
            rs.getInt("power"),
            rs.getObject("target_soc") == null ? null : rs.getInt("target_soc"),
            rs.getObject("average_price") == null ? null : rs.getDouble("average_price"),
            rs.getObject("expected_kwh") == null ? null : rs.getDouble("expected_kwh"),
            rs.getObject("expected_cost") == null ? null : rs.getDouble("expected_cost"),
            ChargingPlan.State.valueOf(rs.getString("state")),
            rs.getString("reason"),
            rs.getString("origin"),
            Instant.ofEpochMilli(rs.getLong("created_at")),
            Instant.ofEpochMilli(rs.getLong("updated_at")));

    private final JdbcClient jdbc;
    private final Clock clock;

    public ChargingPlanRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public ChargingPlan insert(LocalDate day, Instant start, Instant end, int power, Integer targetSoc, Double averagePrice,
                               Double expectedKwh, Double expectedCost, ChargingPlan.State state, String reason,
                               String origin) {
        long now = clock.millis();
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO charging_plan (day, start_ts, end_ts, power, target_soc, average_price, expected_kwh,
                            expected_cost, state, reason, origin, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(day.toString(), start.toEpochMilli(), end.toEpochMilli(), power, targetSoc, averagePrice,
                        expectedKwh, expectedCost, state.name(), reason, origin, now, now)
                .update(keys);
        return findById(keys.getKey().longValue()).orElseThrow();
    }

    public Optional<ChargingPlan> findById(long id) {
        return jdbc.sql("SELECT * FROM charging_plan WHERE id = ?").param(id).query(MAPPER).optional();
    }

    public List<ChargingPlan> forDay(LocalDate day) {
        return jdbc.sql("SELECT * FROM charging_plan WHERE day = ? ORDER BY created_at, id").param(day.toString())
                .query(MAPPER).list();
    }

    public List<ChargingPlan> open() {
        return jdbc.sql("SELECT * FROM charging_plan WHERE state IN ('ARMED', 'RUNNING') ORDER BY start_ts")
                .query(MAPPER).list();
    }

    public void updateState(long id, ChargingPlan.State state, String reason) {
        jdbc.sql("UPDATE charging_plan SET state = ?, reason = COALESCE(?, reason), updated_at = ? WHERE id = ?")
                .params(state.name(), reason, clock.millis(), id)
                .update();
    }
}
