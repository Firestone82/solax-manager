package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.config.DashboardProperties;
import me.firestone82.solaxmanager.report.MonthlyReportService;
import me.firestone82.solaxmanager.report.ReportProperties;
import me.firestone82.solaxmanager.report.ReportRun;
import me.firestone82.solaxmanager.report.ReportScheduler;
import me.firestone82.solaxmanager.report.model.MonthDetail;
import me.firestone82.solaxmanager.report.model.MonthSummary;
import me.firestone82.solaxmanager.report.model.SummaryRow;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;

/** The monthly reports exported to the report directory, and making them again. */
@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final MonthlyReportService reports;
    private final ReportScheduler scheduler;
    private final ReportProperties properties;
    private final DashboardProperties dashboard;

    public ReportController(MonthlyReportService reports, ReportScheduler scheduler, ReportProperties properties, DashboardProperties dashboard) {
        this.reports = reports;
        this.scheduler = scheduler;
        this.properties = properties;
        this.dashboard = dashboard;
    }

    /**
     * @param nextRun    when the next report is due on schedule, null when it is off
     * @param mail       whether reports are mailed (enabled, a server and a recipient)
     * @param recipients who gets the report; empty when the dashboard only shows, it has no login
     * @param running    the report being made now
     */
    public record ReportsDto(boolean scheduled, Instant nextRun, boolean mail, List<ReportProperties.Recipient> recipients, String directory,
                             ReportRun running, List<MonthDto> months, List<ReportRun> runs) {
    }

    /**
     * @param surcharge the part of the second supply's cost charged for taking more than was
     *                  sent (a month's total holds it, its days do not)
     */
    public record MonthDto(YearMonth month, SummaryRow total, double surcharge, boolean excel) {
    }

    public record DetailDto(YearMonth month, SummaryRow total, double surcharge, List<SummaryRow> daily, List<MonthDetail.BestDay> bestExportDays) {
    }

    public record RunRequest(Boolean email) {
    }

    /** @param recipients addresses; the template only matters for one that is not configured */
    public record SendRequest(List<ReportProperties.Recipient> recipients) {
    }

    @GetMapping
    public ReportsDto list() {
        List<MonthDto> months = reports.months().reversed().stream()
                .flatMap(m -> reports.total(m).map(total -> new MonthDto(m, total, surcharge(total), reports.excel(m).isPresent())).stream())
                .toList();
        return new ReportsDto(
                properties.enabled(),
                scheduler.next().map(java.time.ZonedDateTime::toInstant).orElse(null),
                reports.mailEnabled(),
                dashboard.allowControl() ? properties.mail().validRecipients() : List.of(),
                reports.directory().toString(),
                reports.running().map(this::visible).orElse(null),
                months,
                reports.latestRuns(12).stream().map(this::visible).toList());
    }

    private ReportRun visible(ReportRun run) {
        return dashboard.allowControl() ? run : run.withoutAddresses();
    }

    @GetMapping("/{month}")
    public DetailDto detail(@PathVariable YearMonth month) {
        MonthDetail detail = reports.detail(month).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Za " + month + " report není"));
        return new DetailDto(detail.month(), detail.total(), surcharge(detail.total()), detail.daily(), detail.bestExportDays());
    }

    private double surcharge(SummaryRow total) {
        return MonthSummary.overflowSurcharge(total, properties.tariff().second(YearMonth.from(total.date())));
    }

    @GetMapping("/{month}/excel")
    public ResponseEntity<Resource> excel(@PathVariable YearMonth month) {
        Path file = reports.excel(month).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Za " + month + " Excel není"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.getFileName().toString()).build().toString())
                .body(new FileSystemResource(file));
    }

    /** Makes the month's report again in the background; the run says how it ended. */
    @PostMapping("/{month}/run")
    public ResponseEntity<ReportRun> run(@PathVariable YearMonth month, @RequestBody(required = false) RunRequest request) {
        requireControl();
        boolean email = request != null && Boolean.TRUE.equals(request.email());
        try {
            return ResponseEntity.accepted().body(reports.start(month, email, ReportRun.Trigger.MANUAL));
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
    }

    /** Mails a report made before to the given addresses, without making it again. */
    @PostMapping("/{month}/send")
    public ResponseEntity<ReportRun> send(@PathVariable YearMonth month, @RequestBody SendRequest request) {
        requireControl();
        try {
            return ResponseEntity.accepted().body(reports.send(month, request.recipients()));
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
    }

    private void requireControl() {
        if (!dashboard.allowControl()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Ovládání z nástěnky je vypnuté (dashboard.allow-control)");
        }
    }
}
