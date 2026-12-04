package me.firestone82.solaxmanager.report.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * What the web shows of a month: its total, its days and the days the export paid best.
 * Kept next to the summary as {@code detail_<month>.json}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MonthDetail(YearMonth month, SummaryRow total, List<SummaryRow> daily, List<BestDay> bestExportDays) {

    /** @param price average revenue of an exported kWh that day, CZK */
    public record BestDay(int rank, LocalDate day, double export, double revenue, double price) {
    }

    /** The days with the highest grid export revenue (by energy before export was paid). */
    public static List<BestDay> bestExportDays(List<SummaryRow> daily, int count) {
        List<SummaryRow> best = daily.stream()
                .filter(day -> day.exportGrid() > 0)
                .sorted(java.util.Comparator.comparingDouble(SummaryRow::exportRevenueGrid)
                        .thenComparingDouble(SummaryRow::exportGrid)
                        .reversed())
                .limit(count)
                .toList();
        return java.util.stream.IntStream.range(0, best.size())
                .mapToObj(i -> {
                    SummaryRow d = best.get(i);
                    return new BestDay(i + 1, d.date().toLocalDate(), d.exportGrid(), d.exportRevenueGrid(), d.exportRevenueGrid() / d.exportGrid());
                })
                .toList();
    }
}
