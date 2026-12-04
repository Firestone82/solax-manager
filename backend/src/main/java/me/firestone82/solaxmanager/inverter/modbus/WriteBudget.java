package me.firestone82.solaxmanager.inverter.modbus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * Sliding window budget of Modbus writes, kept in the database.
 * <p>
 * Kept on disk so a restart does not hand out a fresh budget: the application stops itself
 * when the budget runs out, systemd starts it again, and an in-memory counter would then let a
 * runaway loop write another full budget every restart.
 */
@Component
public class WriteBudget {

    public enum Decision {
        /** The write may go ahead; it has been counted. */
        GRANTED,
        /** Budget used up, partly by this run - stop the application. */
        EXHAUSTED,
        /** Budget used up entirely by a previous run - refuse, but do not stop again. */
        EXHAUSTED_BEFORE_START
    }

    private final JdbcClient jdbc;
    private final ModbusProperties properties;
    private final Clock clock;

    private int writesThisRun = 0;

    public WriteBudget(JdbcClient jdbc, ModbusProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    public synchronized Decision tryAcquire(String register, int value) {
        long now = clock.millis();

        if (used() >= properties.maxWritesPerWindow()) {
            return writesThisRun > 0 ? Decision.EXHAUSTED : Decision.EXHAUSTED_BEFORE_START;
        }

        jdbc.sql("INSERT INTO modbus_write (ts, register, value) VALUES (?, ?, ?)")
                .params(now, register, value)
                .update();
        writesThisRun++;
        return Decision.GRANTED;
    }

    /** Writes inside the current window. */
    public int used() {
        long since = clock.millis() - properties.writeWindow().toMillis();
        return jdbc.sql("SELECT COUNT(*) FROM modbus_write WHERE ts >= ?")
                .param(since)
                .query(Integer.class)
                .single();
    }

    public int limit() {
        return properties.maxWritesPerWindow();
    }

    /** When the oldest write in the window leaves it, freeing one write. */
    public Optional<Instant> nextFreeAt() {
        long since = clock.millis() - properties.writeWindow().toMillis();
        return jdbc.sql("SELECT MIN(ts) FROM modbus_write WHERE ts >= ?")
                .param(since)
                .query(Long.class)
                .optional()
                .map(ts -> Instant.ofEpochMilli(ts).plus(properties.writeWindow()));
    }

    public void purgeOlderThan(Instant cutoff) {
        jdbc.sql("DELETE FROM modbus_write WHERE ts < ?").param(cutoff.toEpochMilli()).update();
    }
}
