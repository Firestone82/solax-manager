package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.report.excel.SummaryExcelExporter;
import me.firestone82.solaxmanager.report.mail.ReportMailer;
import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.MonthDetail;
import me.firestone82.solaxmanager.report.model.MonthSummary;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import me.firestone82.solaxmanager.report.model.SummaryRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Makes the monthly report: downloads (or reuses) the month's data, works it out, exports the
 * summary, the Excel workbook and the detail for the web into the report directory and mails
 * the report. When anything fails, the error recipients get an email saying at which step and
 * why. A report is made on a thread of its own - a portal export takes minutes - and only one
 * at a time.
 */
@Service
public class MonthlyReportService {

    private static final Logger log = LoggerFactory.getLogger(MonthlyReportService.class);

    public static final String MODULE = "report";
    private static final int BEST_EXPORT_DAYS = 10;
    private static final int MAX_RECIPIENTS = 20;
    private static final Pattern ADDRESS = Pattern.compile("[^\\s@,;:<>()\"\\\\]+@[^\\s@,;:<>()\"\\\\]+\\.[^\\s@,;:<>()\"\\\\.]+");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ReportProperties properties;
    private final ReportFiles files;
    private final ReportData data;
    private final ReportMailer mailer;
    private final ReportRunRepository runs;
    private final ActionLog actions;
    private final JsonMapper json;
    private final Clock clock;
    private final ReportCalculator calculator;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "report");
        thread.setDaemon(true);
        return thread;
    });
    /** The run being made, 0 when none. */
    private final AtomicLong running = new AtomicLong();

    public MonthlyReportService(ReportProperties properties, ReportFiles files, ReportData data, ReportMailer mailer,
                                ReportRunRepository runs, ActionLog actions, JsonMapper json, Clock clock) {
        this.properties = properties;
        this.files = files;
        this.data = data;
        this.mailer = mailer;
        this.runs = runs;
        this.actions = actions;
        this.json = json;
        this.clock = clock;
        this.calculator = new ReportCalculator(properties.tariff());
        int abandoned = runs.abandonRunning("Přerušeno restartem aplikace", clock.instant());
        if (abandoned > 0) {
            log.warn("Report | {} report run(s) were cut off by a restart", abandoned);
        }
    }

    /**
     * Starts making the month's report in the background.
     *
     * @param email mail it (and its failure)
     * @throws IllegalStateException when a report is being made already
     */
    public synchronized ReportRun start(YearMonth month, boolean email, ReportRun.Trigger trigger) {
        if (!month.isBefore(YearMonth.now(clock))) {
            throw new IllegalArgumentException("Report jde udělat jen za skončený měsíc");
        }
        requireIdle();
        long id = runs.start(month, trigger, email, clock.instant());
        return inBackground(id, () -> make(id, month, email, trigger));
    }

    /**
     * Mails a report made before, as it was exported, in the background.
     *
     * @param recipients a configured one gets their own template, another address the given one
     *                   (Czech when it is null)
     * @throws IllegalArgumentException when there is nobody to mail or an address is not one
     * @throws IllegalStateException    when it cannot be mailed now
     */
    public synchronized ReportRun send(YearMonth month, List<ReportProperties.Recipient> recipients) {
        List<ReportProperties.Recipient> to = checked(recipients);
        if (!mailer.enabled()) {
            throw new IllegalStateException("E-mail není nastavený (report.mail)");
        }
        requireIdle();
        MonthDetail detail = detail(month).orElse(null);
        Path excel = excel(month).orElse(null);
        if (detail == null || detail.daily().isEmpty() || excel == null) {
            throw new IllegalStateException("Report za " + label(month) + " není celý, nejdřív ho zpracujte znovu");
        }
        long id = runs.start(month, ReportRun.Trigger.SEND, true, clock.instant());
        runs.mailed(id, List.of(), to);
        return inBackground(id, () -> sendMade(id, detail, excel, to));
    }

    private List<ReportProperties.Recipient> checked(List<ReportProperties.Recipient> recipients) {
        Map<String, ReportProperties.Recipient> byAddress = new LinkedHashMap<>();
        for (ReportProperties.Recipient r : recipients == null ? List.<ReportProperties.Recipient>of() : recipients) {
            String address = r == null || r.address() == null ? "" : r.address().trim();
            ReportProperties.Recipient configured = properties.mail().validRecipients().stream()
                    .filter(c -> c.address().trim().equalsIgnoreCase(address))
                    .findFirst().orElse(null);
            if (configured == null) {
                if (address.length() > 254 || !ADDRESS.matcher(address).matches()) {
                    throw new IllegalArgumentException("Neplatná e-mailová adresa: " + address);
                }
                String template = r.template() == null ? ReportMailer.CZECH : r.template();
                if (!ReportMailer.isReportTemplate(template)) {
                    throw new IllegalArgumentException("Neznámá šablona e-mailu: " + template);
                }
                configured = new ReportProperties.Recipient(address, template);
            }
            byAddress.putIfAbsent(address.toLowerCase(Locale.ROOT), configured);
        }
        if (byAddress.isEmpty()) throw new IllegalArgumentException("Chybí příjemce");
        if (byAddress.size() > MAX_RECIPIENTS) throw new IllegalArgumentException("Najednou jde poslat nejvýš " + MAX_RECIPIENTS + " příjemcům");
        return List.copyOf(byAddress.values());
    }

    private void requireIdle() {
        if (running.get() != 0) {
            throw new IllegalStateException("Report se právě dělá, počkejte, až doběhne");
        }
    }

    private ReportRun inBackground(long id, Runnable work) {
        running.set(id);
        executor.submit(() -> {
            try {
                work.run();
            } finally {
                running.set(0);
            }
        });
        return runs.find(id).orElseThrow();
    }

    public Optional<ReportRun> running() {
        long id = running.get();
        return id == 0 ? Optional.empty() : runs.find(id);
    }

    void make(long runId, YearMonth month, boolean email, ReportRun.Trigger trigger) {
        String label = label(month);
        log.info("Report | making the report of {} ({})", month, trigger);
        try {
            List<MeterEntry> meter = data.meter(month, true);
            List<InverterEntry> inverter = data.inverter(month, true);
            List<SpotPrice> prices = data.prices(month, true);

            MonthSummary summary = summarize(month, meter, inverter, prices);
            Path excel = export(summary);

            String note;
            if (email && mailer.enabled()) {
                note = mail(runId, detailOf(summary), excel, properties.mail().validRecipients());
            } else {
                note = email ? "e-mail se neposílá (report.mail)" : "bez e-mailu";
            }

            SummaryRow t = summary.total();
            String detail = "výroba %.0f kWh, spotřeba %.0f kWh, odběr %.0f kWh, dodávka %.0f kWh, bilance %.0f Kč – %s"
                    .formatted(t.yield(), t.consumption(), t.totalImport(), t.totalExport(), t.profitLoss(), note);
            runs.finish(runId, ReportRun.Status.OK, null, detail, clock.instant());
            actions.changed(MODULE, ActionType.REPORT, "Měsíční report za " + label, detail);
        } catch (ReportException e) {
            fail(runId, month, email, trigger, e);
        } catch (Exception e) {
            fail(runId, month, email, trigger, new ReportException(ReportException.Step.CALCULATION, e.toString(), e));
        }
    }

    private void sendMade(long runId, MonthDetail detail, Path excel, List<ReportProperties.Recipient> to) {
        String title = "Měsíční report za " + label(detail.month());
        try {
            String note = mail(runId, detail, excel, to);
            runs.finish(runId, ReportRun.Status.OK, null, note, clock.instant());
            actions.changed(MODULE, ActionType.REPORT, title, note);
        } catch (Exception e) {
            // whoever pressed the button sees it on the dashboard, no error email
            log.error("Report | sending the report of {} failed: {}", detail.month(), e.getMessage(), e);
            runs.finish(runId, ReportRun.Status.FAILED, ReportException.Step.MAIL, e.getMessage(), clock.instant());
            actions.failed(MODULE, ActionType.REPORT, title + " se nepodařilo odeslat", e.getMessage());
        }
    }

    /** Mails the report and keeps who got it; fails only when nobody did. Returns a note on it. */
    private String mail(long runId, MonthDetail detail, Path excel, List<ReportProperties.Recipient> to) {
        ReportMailer.Delivery result;
        try {
            result = mailer.sendReport(to, variables(detail), List.of(excel), d -> runs.mailed(runId, d.delivered(), d.undelivered()));
        } catch (Exception e) {
            throw new ReportException(ReportException.Step.MAIL, e.getMessage(), e);
        }
        int sent = result.delivered().size();
        if (sent == 0) {
            throw new ReportException(ReportException.Step.MAIL, "E-mail se nepodařilo odeslat: " + result.error());
        }
        return sent == to.size() ? "odeslán " + recipients(sent) : "odeslán jen " + sent + " z " + to.size() + " příjemců";
    }

    private void fail(long runId, YearMonth month, boolean email, ReportRun.Trigger trigger, ReportException e) {
        log.error("Report | the report of {} failed at {}: {}", month, e.step(), e.getMessage(), e);
        runs.finish(runId, ReportRun.Status.FAILED, e.step(), e.getMessage(), clock.instant());
        actions.failed(MODULE, ActionType.REPORT, "Měsíční report za " + label(month) + " selhal", e.step().label(true) + ": " + e.getMessage());

        if (email) {
            List<Path> attachments = e.screenshot() != null && Files.isRegularFile(e.screenshot()) ? List.of(e.screenshot()) : List.of();
            mailer.sendError(Map.of("cs", errorVariables(month, trigger, e, true), "en", errorVariables(month, trigger, e, false)), attachments);
        }
    }

    // ---------------------------------------------------------------- working it out

    MonthSummary summarize(YearMonth month, List<MeterEntry> meter, List<InverterEntry> inverter, List<SpotPrice> prices) {
        List<SummaryRow> quarters = calculator.quarterHours(MeterEntry.quarterHourly(meter), InverterEntry.quarterHourly(inverter), prices);
        if (quarters.isEmpty()) {
            throw new ReportException(ReportException.Step.CALCULATION, "Za " + month + " nevyšla ani jedna čtvrthodina – data se nepotkávají v čase");
        }
        return MonthSummary.of(month, quarters, properties.tariff().second(month));
    }

    /** Writes the summary, the detail and the workbook; returns the workbook. */
    Path export(MonthSummary summary) {
        YearMonth month = summary.month();
        try {
            writeJson(files.summaryJson(month), summary.total());
            writeJson(files.detailJson(month), detailOf(summary));
            Path excel = files.summaryExcel(month);
            new SummaryExcelExporter().export(summary, earlierMonths(month), excel);
            log.info("Report | {} exported to {}", month, excel.getParent().toAbsolutePath());
            return excel;
        } catch (Exception e) {
            throw new ReportException(ReportException.Step.EXPORT, "Soubory reportu nejde uložit do " + files.root().toAbsolutePath() + ": " + e.getMessage(), e);
        }
    }

    private MonthDetail detailOf(MonthSummary summary) {
        return new MonthDetail(summary.month(), summary.total(), summary.daily(), MonthDetail.bestExportDays(summary.daily(), BEST_EXPORT_DAYS));
    }

    /** Totals of the months before, newest first. */
    private List<SummaryRow> earlierMonths(YearMonth month) {
        List<SummaryRow> rows = new ArrayList<>();
        for (YearMonth m : files.summaryMonths()) {
            if (m.isBefore(month)) total(m).ifPresent(rows::add);
        }
        rows.sort(Comparator.comparing(SummaryRow::date).reversed());
        return rows;
    }

    private void writeJson(Path file, Object value) throws Exception {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, json.writerWithDefaultPrettyPrinter().writeValueAsString(value));
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    // ---------------------------------------------------------------- reading what was exported

    public List<YearMonth> months() {
        return files.summaryMonths();
    }

    public Optional<SummaryRow> total(YearMonth month) {
        Path file = files.summaryJson(month);
        if (!Files.isRegularFile(file)) return Optional.empty();
        try {
            return Optional.of(json.readValue(file.toFile(), SummaryRow.class));
        } catch (Exception e) {
            log.warn("Report | cannot read {}: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The month's days and best export days. Months exported before there was a detail (or by
     * SolaxStatistics) are worked out again from their downloaded data, when it is there.
     */
    public Optional<MonthDetail> detail(YearMonth month) {
        Path file = files.detailJson(month);
        if (Files.isRegularFile(file)) {
            try {
                return Optional.of(json.readValue(file.toFile(), MonthDetail.class));
            } catch (Exception e) {
                log.warn("Report | cannot read {}: {}", file, e.getMessage());
            }
        }
        Optional<SummaryRow> total = total(month);
        if (total.isEmpty()) return Optional.empty();
        if (data.cached(month)) {
            try {
                MonthSummary summary = summarize(month, data.meter(month, false), data.inverter(month, false), data.prices(month, false));
                MonthDetail detail = detailOf(summary);
                writeJson(file, detail);
                return Optional.of(detail);
            } catch (Exception e) {
                log.warn("Report | the days of {} cannot be worked out: {}", month, e.getMessage());
            }
        }
        return Optional.of(new MonthDetail(month, total.get(), List.of(), List.of()));
    }

    public Optional<Path> excel(YearMonth month) {
        Path file = files.summaryExcel(month);
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    public List<ReportRun> latestRuns(int limit) {
        return runs.latest(limit);
    }

    public boolean mailEnabled() {
        return mailer.enabled();
    }

    public Path directory() {
        return files.root().toAbsolutePath();
    }

    // ---------------------------------------------------------------- emails

    private Map<String, Object> variables(MonthDetail detail) {
        SummaryRow t = detail.total();
        ReportProperties.Second second = properties.tariff().second(detail.month());
        double surcharge = MonthSummary.overflowSurcharge(t, second);
        Map<String, Object> v = new HashMap<>();
        v.put("date", detail.month());
        v.put("year", detail.month().getYear());
        v.put("consumption", t.consumption());
        v.put("yield", t.yield());
        v.put("importGrid", t.importGrid());
        v.put("exportGrid", t.exportGrid());
        v.put("importSelf", t.importSelf());
        v.put("exportSelf", t.exportSelf());
        v.put("totalImport", t.totalImport());
        v.put("totalExport", t.totalExport());
        v.put("importCostGrid", t.importCostGrid());
        // the self import cost holds the overflow surcharge; the email shows it without it too
        v.put("importCostSelf", t.importCostSelf());
        v.put("importCostSelfBase", t.importCostSelf() - surcharge);
        v.put("importSurchargeSelf", surcharge);
        v.put("overflowKwh", Math.max(0, t.importSelf() - t.exportSelf()));
        v.put("overflowPrice", second.overflowPrice());
        v.put("showSecondSurcharge", second.hasOverflowSurcharge());
        v.put("exportRevenueGrid", t.exportRevenueGrid());
        v.put("exportRevenueSelf", t.exportRevenueSelf());
        v.put("totalImportCost", t.totalImportCost());
        v.put("totalExportRevenue", t.totalExportRevenue());
        v.put("selfConsummated", t.selfConsummated());
        v.put("savings", t.savings());
        v.put("selfUsePercentage", t.selfUsePercentage());
        v.put("timestamp", LocalDateTime.now(clock).format(STAMP));
        v.put("bestExportDays", detail.bestExportDays().stream()
                .map(d -> Map.<String, Object>of("rank", d.rank(), "day", d.day(), "export", round(d.export()),
                        "revenue", round(d.revenue()), "price", round(d.price())))
                .toList());
        v.replaceAll((k, value) -> value instanceof Double d ? round(d) : value);
        return v;
    }

    private Map<String, Object> errorVariables(YearMonth month, ReportRun.Trigger trigger, ReportException e, boolean czech) {
        Map<String, Object> v = new HashMap<>();
        v.put("date", month);
        v.put("year", YearMonth.now(clock).getYear());
        v.put("step", e.step().label(czech));
        v.put("trigger", trigger.label(czech));
        v.put("timestamp", LocalDateTime.now(clock).format(STAMP));
        v.put("message", e.getMessage());
        v.put("details", details(e));
        return v;
    }

    /** The cause chain and the start of the stack trace - enough to see where it broke. */
    private static String details(Throwable e) {
        StringWriter out = new StringWriter();
        e.printStackTrace(new PrintWriter(out));
        String[] lines = out.toString().split("\\R");
        StringBuilder text = new StringBuilder();
        int frames = 0;
        for (String line : lines) {
            boolean frame = line.trim().startsWith("at ");
            if (frame && ++frames > 25) continue;
            if (!frame) frames = 0;
            text.append(line).append('\n');
        }
        return text.toString().strip();
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static String recipients(int count) {
        return count == 1 ? "1 příjemci" : count + " příjemcům";
    }

    private static String label(YearMonth month) {
        return month.getMonthValue() + "/" + month.getYear();
    }
}
