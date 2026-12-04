package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class ModeChangeRepository {

    private static final RowMapper<ModeChange> MAPPER = (rs, n) -> new ModeChange(
            rs.getLong("id"),
            Instant.ofEpochMilli(rs.getLong("ts")),
            rs.getString("from_mode") == null ? null : WorkMode.valueOf(rs.getString("from_mode")),
            WorkMode.valueOf(rs.getString("to_mode")),
            rs.getString("origin"),
            rs.getString("transport") == null ? null : Transport.valueOf(rs.getString("transport")));

    private final JdbcClient jdbc;

    public ModeChangeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Instant ts, WorkMode from, WorkMode to, String origin, Transport transport) {
        jdbc.sql("INSERT INTO mode_change (ts, from_mode, to_mode, origin, transport) VALUES (?, ?, ?, ?, ?)")
                .params(ts.toEpochMilli(), from == null ? null : from.name(), to.name(), origin,
                        transport == null ? null : transport.name())
                .update();
    }

    public List<ModeChange> between(Instant from, Instant to) {
        return jdbc.sql("SELECT * FROM mode_change WHERE ts >= ? AND ts < ? ORDER BY ts, id")
                .params(from.toEpochMilli(), to.toEpochMilli())
                .query(MAPPER)
                .list();
    }

    public Optional<ModeChange> lastBefore(Instant ts) {
        return jdbc.sql("SELECT * FROM mode_change WHERE ts < ? ORDER BY ts DESC, id DESC LIMIT 1")
                .param(ts.toEpochMilli())
                .query(MAPPER)
                .optional();
    }

    public Optional<ModeChange> last() {
        return lastBefore(Instant.ofEpochMilli(Long.MAX_VALUE));
    }
}
