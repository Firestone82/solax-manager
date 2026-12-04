package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class RemoteSessionRepository {

    private static final RowMapper<RemoteSession> MAPPER = (rs, n) -> new RemoteSession(
            rs.getLong("id"),
            RemoteSession.Kind.valueOf(rs.getString("kind")),
            Transport.valueOf(rs.getString("transport")),
            rs.getString("origin"),
            Instant.ofEpochMilli(rs.getLong("started_at")),
            nullableInstant(rs.getObject("ends_at")),
            rs.getObject("target_soc") == null ? null : rs.getInt("target_soc"),
            rs.getInt("power"),
            rs.getString("restore_mode") == null ? null : WorkMode.valueOf(rs.getString("restore_mode")),
            RemoteSession.State.valueOf(rs.getString("state")),
            nullableInstant(rs.getObject("ended_at")),
            rs.getString("end_reason"),
            rs.getString("mode") == null ? null : WorkMode.valueOf(rs.getString("mode")),
            rs.getInt("managed") == 1);

    private final JdbcClient jdbc;

    public RemoteSessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public RemoteSession insert(RemoteSession.Kind kind, Transport transport, String origin, Instant startedAt,
                                Instant endsAt, Integer targetSoc, int power, WorkMode restoreMode,
                                WorkMode mode, boolean managed) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO remote_session (kind, transport, origin, started_at, ends_at, target_soc, power,
                            restore_mode, state, mode, managed)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?)""")
                .params(kind.name(), transport.name(), origin, startedAt.toEpochMilli(),
                        endsAt == null ? null : endsAt.toEpochMilli(), targetSoc, power,
                        restoreMode == null ? null : restoreMode.name(),
                        mode == null ? null : mode.name(), managed ? 1 : 0)
                .update(keys);

        long id = keys.getKey() == null ? 0 : keys.getKey().longValue();
        return findById(id).orElseThrow();
    }

    public Optional<RemoteSession> findById(long id) {
        return jdbc.sql("SELECT * FROM remote_session WHERE id = ?").param(id).query(MAPPER).optional();
    }

    public Optional<RemoteSession> findActive() {
        return jdbc.sql("SELECT * FROM remote_session WHERE state = 'ACTIVE' ORDER BY started_at DESC LIMIT 1")
                .query(MAPPER)
                .optional();
    }

    public List<RemoteSession> overlapping(Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT * FROM remote_session
                        WHERE started_at < ? AND COALESCE(ended_at, ends_at, ?) >= ?
                        ORDER BY started_at""")
                .params(to.toEpochMilli(), to.toEpochMilli(), from.toEpochMilli())
                .query(MAPPER)
                .list();
    }

    public void extend(long id, Instant endsAt) {
        jdbc.sql("UPDATE remote_session SET ends_at = ? WHERE id = ? AND state = 'ACTIVE'")
                .params(endsAt.toEpochMilli(), id)
                .update();
    }

    public void end(long id, Instant at, String reason) {
        jdbc.sql("UPDATE remote_session SET state = 'ENDED', ended_at = ?, end_reason = ? WHERE id = ? AND state = 'ACTIVE'")
                .params(at.toEpochMilli(), reason, id)
                .update();
    }

    private static Instant nullableInstant(Object value) {
        return value == null ? null : Instant.ofEpochMilli(((Number) value).longValue());
    }
}
