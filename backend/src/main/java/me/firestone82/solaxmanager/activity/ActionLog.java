package me.firestone82.solaxmanager.activity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        ClientSource source = ClientSource.current().orElse(null);

        String line = "[" + module + "] " + title + (detail == null || detail.isBlank() ? "" : " - " + detail)
                + (source == null ? "" : " (" + source.label() + ")");
        if (!success) {
            log.error(line);
        } else if (changed) {
            log.info(line);
        } else {
            log.debug(line);
        }

        try {
            jdbc.sql("""
                            INSERT INTO action_log (ts, module, type, title, detail, success, changed,
                                                    source_name, source_device, source_address)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(now.toEpochMilli(), module, type.name(), title, detail, success ? 1 : 0, changed ? 1 : 0,
                            source == null ? null : source.name(), source == null ? null : source.device(),
                            source == null ? null : source.address())
                    .update();
        } catch (Exception e) {
            log.warn("Could not store activity entry: {}", e.getMessage());
        }
    }

    public List<ActionEntry> between(Instant from, Instant to, boolean onlyChanges, int limit) {
        return jdbc.sql("""
                        SELECT id, ts, module, type, title, detail, success, changed,
                               source_name, source_device, source_address FROM action_log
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
                        rs.getInt("changed") == 1,
                        source(rs.getString("source_name"), rs.getString("source_device"), rs.getString("source_address"))))
                .list();
    }

    public record Failure(long id, Instant latest, String module, String title, String detail, int count) {
    }

    private record FailureKey(LocalDate day, String module, String type, String title) {
    }

    /** Repeated failures of the same action on the same local day share a row, newest first. */
    public List<Failure> failures(LocalDate from, LocalDate to) {
        var zone = clock.getZone();
        Map<FailureKey, Failure> failures = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT id, ts, module, type, title, detail FROM action_log
                        WHERE success = 0 AND ts >= ? AND ts < ?
                        ORDER BY ts DESC, id DESC""")
                .params(from.atStartOfDay(zone).toInstant().toEpochMilli(),
                        to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
                .query((RowCallbackHandler) rs -> {
                    Instant at = Instant.ofEpochMilli(rs.getLong("ts"));
                    String module = rs.getString("module");
                    String title = rs.getString("title");
                    var key = new FailureKey(at.atZone(zone).toLocalDate(), module, rs.getString("type"), title);
                    Failure existing = failures.get(key);
                    if (existing == null) {
                        failures.put(key, new Failure(rs.getLong("id"), at, module, title, rs.getString("detail"), 1));
                    } else {
                        failures.put(key, new Failure(existing.id(), existing.latest(), module, title,
                                existing.detail(), existing.count() + 1));
                    }
                });
        return List.copyOf(failures.values());
    }

    private static ClientSource source(String name, String device, String address) {
        return name == null && device == null && address == null ? null : new ClientSource(name, device, address);
    }

    public void purgeOlderThan(Instant cutoff) {
        jdbc.sql("DELETE FROM action_log WHERE ts < ?").param(cutoff.toEpochMilli()).update();
    }
}
