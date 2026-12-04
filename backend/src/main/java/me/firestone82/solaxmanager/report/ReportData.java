package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import me.firestone82.solaxmanager.report.source.CezScraper;
import me.firestone82.solaxmanager.report.source.OtePriceScraper;
import me.firestone82.solaxmanager.report.source.SolaxPortalScraper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The three inputs of a month: from the report directory when they were downloaded before,
 * otherwise from the portals - and then kept there. Only complete months are kept.
 */
@Component
public class ReportData {

    private static final Logger log = LoggerFactory.getLogger(ReportData.class);

    /** The day-ahead market trades quarter hours since October 2025. */
    private static final YearMonth FIRST_QUARTER_HOUR_MONTH = YearMonth.of(2025, 10);

    private final ReportFiles files;
    private final CezScraper cez;
    private final SolaxPortalScraper solax;
    private final OtePriceScraper ote;
    private final ReportProperties properties;
    private final Clock clock;

    public ReportData(ReportFiles files, CezScraper cez, SolaxPortalScraper solax, OtePriceScraper ote, ReportProperties properties, Clock clock) {
        this.files = files;
        this.cez = cez;
        this.solax = solax;
        this.ote = ote;
        this.properties = properties;
        this.clock = clock;
    }

    public List<MeterEntry> meter(YearMonth month, boolean download) {
        Optional<List<MeterEntry>> cached = files.readMeter(month);
        if (cached.isPresent()) return cached.get();
        if (month.isBefore(properties.cez().dataFrom())) {
            // the portal has nothing this old; the inverter's counters stand for the grid then
            return emptyMeter(month);
        }
        requireDownload(download, ReportException.Step.METER, month);
        List<MeterEntry> rows = cez.scrape(month);
        if (complete(month)) files.writeMeter(month, rows);
        return rows;
    }

    public List<InverterEntry> inverter(YearMonth month, boolean download) {
        Optional<List<InverterEntry>> cached = files.readInverter(month);
        if (cached.isPresent()) return cached.get();
        requireDownload(download, ReportException.Step.INVERTER, month);
        List<InverterEntry> rows = solax.scrape(month);
        if (complete(month)) files.writeInverter(month, rows);
        return rows;
    }

    public List<SpotPrice> prices(YearMonth month, boolean download) {
        Optional<List<SpotPrice>> cached = files.readPrices(month);
        // caches written before the switch hold one price an hour, which is the price of each of its quarters
        if (cached.isPresent() && (month.isBefore(FIRST_QUARTER_HOUR_MONTH) || cached.get().stream().anyMatch(p -> p.dateTime().getMinute() != 0))) {
            return cached.get();
        }
        if (!download && cached.isPresent()) return cached.get();
        requireDownload(download, ReportException.Step.PRICES, month);
        try {
            List<SpotPrice> rows = ote.scrape(month);
            if (complete(month)) files.writePrices(month, rows);
            return rows;
        } catch (ReportException e) {
            if (cached.isPresent()) {
                log.warn("Report | quarter-hour prices of {} not downloaded, using the hourly ones: {}", month, e.getMessage());
                return cached.get();
            }
            throw e;
        }
    }

    /** Whether all three inputs are in the directory, so the month can be put together without the portals. */
    public boolean cached(YearMonth month) {
        return files.readPrices(month).isPresent() && files.readInverter(month).isPresent()
                && (month.isBefore(properties.cez().dataFrom()) || files.readMeter(month).isPresent());
    }

    private boolean complete(YearMonth month) {
        return month.isBefore(YearMonth.now(clock));
    }

    private static void requireDownload(boolean download, ReportException.Step step, YearMonth month) {
        if (!download) {
            throw new ReportException(step, "Data za " + month + " nejsou stažená");
        }
    }

    private static List<MeterEntry> emptyMeter(YearMonth month) {
        List<MeterEntry> rows = new ArrayList<>();
        // stamped with the END of the quarter, so the last one is the next month's midnight
        LocalDateTime end = month.plusMonths(1).atDay(1).atStartOfDay();
        for (LocalDateTime t = month.atDay(1).atStartOfDay().withMinute(15); !t.isAfter(end); t = t.plusMinutes(15)) {
            rows.add(new MeterEntry(t, 0, 0));
        }
        return rows;
    }
}
