package me.firestone82.solaxmanager.report;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

@Repository
public class ReportRunRepository {

    private final JdbcClient jdbc;

    public ReportRunRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long start(YearMonth month, ReportRun.Trigger trigger, boolean email, Instant at) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO report_run (month, trigger, email, started_at, status, emails_sent) VALUES (?, ?, ?, ?, 'RUNNING', 0)")
                .params(month.toString(), trigger.name(), email ? 1 : 0, at.toEpochMilli())
                .update(keys);
        return keys.getKey().longValue();
    }

    public void finish(long id, ReportRun.Status status, ReportException.Step step, String message, int emailsSent, Instant at) {
        jdbc.sql("UPDATE report_run SET status = ?, step = ?, message = ?, emails_sent = ?, finished_at = ? WHERE id = ?")
                .params(status.name(), step == null ? null : step.name(), message, emailsSent, at.toEpochMilli(), id)
                .update();
    }

    /** Runs cut off by a restart never finish on their own. */
    public int abandonRunning(String message, Instant at) {
        return jdbc.sql("UPDATE report_run SET status = 'FAILED', message = ?, finished_at = ? WHERE status = 'RUNNING'")
                .params(message, at.toEpochMilli())
                .update();
    }

    public Optional<ReportRun> find(long id) {
        return jdbc.sql("SELECT * FROM report_run WHERE id = ?").param(id).query(ReportRunRepository::map).optional();
    }

    public List<ReportRun> latest(int limit) {
        return jdbc.sql("SELECT * FROM report_run ORDER BY started_at DESC, id DESC LIMIT ?").param(limit).query(ReportRunRepository::map).list();
    }

    public boolean anyFor(YearMonth month) {
        return jdbc.sql("SELECT COUNT(*) FROM report_run WHERE month = ?").param(month.toString()).query(Integer.class).single() > 0;
    }

    private static ReportRun map(ResultSet rs, int row) throws SQLException {
        long finished = rs.getLong("finished_at");
        boolean noFinish = rs.wasNull();
        String step = rs.getString("step");
        return new ReportRun(
                rs.getLong("id"),
                YearMonth.parse(rs.getString("month")),
                ReportRun.Trigger.valueOf(rs.getString("trigger")),
                rs.getInt("email") == 1,
                Instant.ofEpochMilli(rs.getLong("started_at")),
                noFinish ? null : Instant.ofEpochMilli(finished),
                ReportRun.Status.valueOf(rs.getString("status")),
                step == null ? null : ReportException.Step.valueOf(step),
                rs.getString("message"),
                rs.getInt("emails_sent"));
    }
}
