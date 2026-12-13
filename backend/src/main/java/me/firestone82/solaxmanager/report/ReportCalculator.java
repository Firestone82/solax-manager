package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import me.firestone82.solaxmanager.report.model.SummaryRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Joins the ČEZ meter, the SolaX history and the spot prices into a row per quarter hour, with
 * the same arithmetic SolaxStatistics used:
 * <ul>
 *     <li>the meter says what went to and from the metered grid; whatever the inverter counted
 *     beyond that went to and from the second supply;</li>
 *     <li>before export was possible (report.tariff.export-since) the inverter's own counters
 *     stand for the grid and nothing is paid for export;</li>
 *     <li>export is paid the spot price minus the fee of its month.</li>
 * </ul>
 */
public class ReportCalculator {

    private static final Logger log = LoggerFactory.getLogger(ReportCalculator.class);

    private final ReportProperties.Tariff tariff;

    public ReportCalculator(ReportProperties.Tariff tariff) {
        this.tariff = tariff;
    }

    public List<SummaryRow> quarterHours(Map<LocalDateTime, MeterEntry> meter, Map<LocalDateTime, InverterEntry> inverter, List<SpotPrice> prices) {
        NavigableMap<LocalDateTime, InverterEntry> inverterByTime = new TreeMap<>(inverter);
        // a source repeating a time (the autumn DST hour) must not fail the month - the first price stays
        Map<LocalDateTime, SpotPrice> priceByTime = prices.stream()
                .collect(Collectors.toMap(SpotPrice::dateTime, p -> p, (first, duplicate) -> first));

        return meter.entrySet().stream()
                .map(e -> {
                    LocalDateTime quarter = e.getKey();
                    SpotPrice price = priceOf(priceByTime, quarter);
                    InverterEntry stats = inverterOf(inverterByTime, quarter);
                    if (e.getValue() == null || price == null || stats == null) {
                        log.warn("Report | missing data for {} (meter={}, price={}, inverter={})", quarter, e.getValue() != null, price != null, stats != null);
                        return null;
                    }
                    return row(quarter, e.getValue(), stats, price);
                })
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(SummaryRow::date))
                .toList();
    }

    /** Months cached before the quarter-hour market hold one price per hour. */
    private static SpotPrice priceOf(Map<LocalDateTime, SpotPrice> prices, LocalDateTime quarter) {
        SpotPrice price = prices.get(quarter);
        return price != null ? price : prices.get(quarter.truncatedTo(ChronoUnit.HOURS));
    }

    /** The quarter itself, or the last one before it. */
    private static InverterEntry inverterOf(NavigableMap<LocalDateTime, InverterEntry> inverter, LocalDateTime quarter) {
        InverterEntry exact = inverter.get(quarter);
        if (exact != null) return exact;
        Map.Entry<LocalDateTime, InverterEntry> floor = inverter.floorEntry(quarter);
        return floor == null ? null : floor.getValue();
    }

    SummaryRow row(LocalDateTime quarter, MeterEntry meter, InverterEntry stats, SpotPrice price) {
        YearMonth month = YearMonth.from(quarter);
        boolean noExport = month.isBefore(tariff.exportSince());

        double consumption = stats.consumptionMWh() * 1000;
        double yield = stats.yieldMWh() * 1000;

        double spot = price.czkPriceMWh() / 1000;
        double importPriceGrid = tariff.importPrice() > 0 ? tariff.importPrice() : spot;
        ReportProperties.Second second = tariff.second(month);
        double importPriceSelf = second.importPrice(quarter.getHour());

        double importGrid = noExport ? stats.importMWh() * 1000 : meter.importMWh();
        double importSelf = Math.max(stats.importMWh() * 1000 - importGrid, 0);

        double exportGrid = noExport ? stats.exportMWh() * 1000 : meter.exportMWh();
        double exportSelf = Math.max(stats.exportMWh() * 1000 - exportGrid, 0);
        double exportFee = noExport ? 0 : tariff.exportFee(month);
        double exportRevenueGrid = noExport ? 0 : exportGrid * spot - exportGrid * exportFee;

        double selfConsumed = consumption - importGrid - importSelf;
        double selfUse = consumption == 0 ? 100 : Math.max(selfConsumed / consumption * 100, 0);

        return new SummaryRow(quarter, yield, consumption, spot,
                importGrid, importSelf, importGrid * importPriceGrid, importSelf * importPriceSelf,
                exportGrid, exportSelf, exportRevenueGrid, second.netMetering() ? 0 : exportSelf * second.exportPrice(),
                selfConsumed, selfConsumed * importPriceGrid, selfUse);
    }
}
