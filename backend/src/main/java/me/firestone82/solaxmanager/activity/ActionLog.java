package me.firestone82.solaxmanager.activity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Records what the automation did and why - into the database for the dashboard, and into
 * the log file as the durable record.
 */
@Service
public class ActionLog {

    private static final Logger log = LoggerFactory.getLogger("activity");

    private final JdbcClient jdbc;
    private final Clock clock;

    public ActionLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** A check that changed something (or tried to). */
    public void changed(String module, ActionType type, String title, String detail) {
        record(module, type, title, detail, true, true);
    }

    /** A check that looked and found nothing to do. */
    public void unchanged(String module, String title, String detail) {
        record(module, ActionType.CHECK, title, detail, true, false);
    }

    public void failed(String module, ActionType type, String title, String detail) {
        record(module, type, title, detail, false, true);
    }

    public void record(String module, ActionType type, String title, String detail, boolean success, boolean changed) {
        Instant now = clock.instant();

        String line = "[" + module + "] " + title + (detail == null || detail.isBlank() ? "" : " - " + detail);
        if (!success) {
            log.error(line);
        } else if (changed) {
            log.info(line);
        } else {
            log.debug(line);
        }

        try {
            jdbc.sql("""
                            INSERT INTO action_log (ts, module, type, title, detail, success, changed)
                            VALUES (?, ?, ?, ?, ?, ?, ?)""")
                    .params(now.toEpochMilli(), module, type.name(), title, detail, success ? 1 : 0, changed ? 1 : 0)
                    .update();
        } catch (Exception e) {
            log.warn("Could not store activity entry: {}", e.getMessage());
        }
    }

    public List<ActionEntry> between(Instant from, Instant to, boolean onlyChanges, int limit) {
        return jdbc.sql("""
                        SELECT id, ts, module, type, title, detail, success, changed FROM action_log
                        WHERE ts >= ? AND ts < ? AND (? = 0 OR changed = 1 OR success = 0)
                        ORDER BY ts DESC, id DESC LIMIT ?""")
                .params(from.toEpochMilli(), to.toEpochMilli(), onlyChanges ? 1 : 0, limit)
                .query((rs, n) -> new ActionEntry(
                        rs.getLong("id"),
                        Instant.ofEpochMilli(rs.getLong("ts")),
                        rs.getString("module"),
                        ActionType.valueOf(rs.getString("type")),
                        rs.getString("title"),
                        rs.getString("detail"),
                        rs.getInt("success") == 1,
                        rs.getInt("changed") == 1))
                .list();
    }

    public void purgeOlderThan(Instant cutoff) {
        jdbc.sql("DELETE FROM action_log WHERE ts < ?").param(cutoff.toEpochMilli()).update();
    }
}
