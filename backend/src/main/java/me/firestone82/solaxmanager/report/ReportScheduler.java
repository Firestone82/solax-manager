package me.firestone82.solaxmanager.report;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.YearMonth;
import java.util.Optional;

/**
 * Makes the previous month's report on schedule (the first of a month at nine by default) -
 * and after a restart, when the application was down at that time and the month has no
 * report yet.
 */
@Component
public class ReportScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReportScheduler.class);

    private final MonthlyReportService reports;
    private final ReportProperties properties;
    private final ReportFiles files;
    private final ReportRunRepository runs;
    private final Clock clock;
    private final boolean scheduling;

    public ReportScheduler(MonthlyReportService reports, ReportProperties properties, ReportFiles files, ReportRunRepository runs, Clock clock,
                           @Value("${app.scheduling.enabled:true}") boolean scheduling) {
        this.reports = reports;
        this.properties = properties;
        this.files = files;
        this.runs = runs;
        this.clock = clock;
        this.scheduling = scheduling;
    }

    @Scheduled(cron = "${report.cron}", zone = "${app.zone}")
    void monthly() {
        if (!properties.enabled()) return;
        start(ReportRun.Trigger.SCHEDULE);
    }

    @EventListener(ApplicationReadyEvent.class)
    void catchUp() {
        if (!scheduling || !properties.enabled()) return;
        YearMonth previous = YearMonth.now(clock).minusMonths(1);
        ZonedDateTime now = ZonedDateTime.now(clock);
        ZonedDateTime monthStart = YearMonth.now(clock).atDay(1).atStartOfDay(clock.getZone());
        ZonedDateTime due = CronExpression.parse(properties.cron()).next(monthStart.minusSeconds(1));
        if (due == null || now.isBefore(due)) return;
        if (Files.isRegularFile(files.summaryJson(previous)) || runs.anyFor(previous)) return;
        log.info("Report | the report of {} was due at {} and was not made - making it now", previous, due);
        start(ReportRun.Trigger.CATCH_UP);
    }

    /** When the next scheduled report is due, if it is on. */
    public Optional<ZonedDateTime> next() {
        if (!properties.enabled()) return Optional.empty();
        return Optional.ofNullable(CronExpression.parse(properties.cron()).next(ZonedDateTime.now(clock)));
    }

    private void start(ReportRun.Trigger trigger) {
        try {
            reports.start(YearMonth.now(clock).minusMonths(1), true, trigger);
        } catch (RuntimeException e) {
            log.warn("Report | not started: {}", e.getMessage());
        }
    }
}
