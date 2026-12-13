package me.firestone82.solaxmanager.report.model;

import me.firestone82.solaxmanager.report.ReportProperties;

import java.time.YearMonth;
import java.util.List;

/**
 * A month put together: its quarter hours, hours, days and the total.
 *
 * <p>Legacy contracts settle the second supply per day and per month, as SolaxStatistics did.
 * Contracts without netting instead retain the sum of all quarter-hour costs and revenues.
 */
public record MonthSummary(YearMonth month, List<SummaryRow> quarterHourly, List<SummaryRow> hourly, List<SummaryRow> daily, SummaryRow total) {

    public static MonthSummary of(YearMonth month, List<SummaryRow> quarterHourly, ReportProperties.Second second) {
        List<SummaryRow> hourly = SummaryRow.aggregate(quarterHourly, SummaryRow.Granularity.HOUR);
        List<SummaryRow> daily = settle(SummaryRow.aggregate(hourly, SummaryRow.Granularity.DAY), second, false);
        SummaryRow total = settle(SummaryRow.aggregate(daily, SummaryRow.Granularity.MONTH), second, true).getFirst();
        return new MonthSummary(month, quarterHourly, hourly, daily, total);
    }

    public static List<SummaryRow> settle(List<SummaryRow> rows, ReportProperties.Second second, boolean overflowCharge) {
        if (!second.netMetering()) return rows;
        return rows.stream().map(row -> {
            double surplus = row.exportSelf() - row.importSelf();
            double exportRevenueSelf = surplus > 0 ? surplus * second.exportPrice() : row.exportRevenueSelf();
            double importCostSelf = row.importSelf() * second.importPrice(row.date().getHour())
                    + (overflowCharge ? overflowSurcharge(row, second) : 0);
            return row.withSecondSupply(exportRevenueSelf, importCostSelf);
        }).toList();
    }

    /** What taking more from the second supply than was sent to it costs on top, 0 when the export covers it. */
    public static double overflowSurcharge(SummaryRow row, ReportProperties.Second second) {
        if (!second.hasOverflowSurcharge()) return 0;
        double overflow = row.importSelf() - row.exportSelf();
        return overflow > 0 ? overflow * second.overflowPrice() : 0;
    }
}
