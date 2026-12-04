package me.firestone82.solaxmanager.report.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

/**
 * Energy and money of one period - a quarter hour up to a year. "Grid" is the metered
 * connection (ČEZ), "self" the second supply. Energies are kWh, money CZK. The names are those
 * of the exported JSON files, which older summaries were written with too.
 *
 * @param exportPriceGrid spot price, CZK/kWh (averaged for an hour, 0 for longer periods)
 * @param selfConsummated what the house used of its own production, kWh
 * @param savings         what that would have cost from the grid
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SummaryRow(
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime date,
        double yield,
        double consumption,
        double exportPriceGrid,
        double importGrid,
        double importSelf,
        double importCostGrid,
        double importCostSelf,
        double exportGrid,
        double exportSelf,
        double exportRevenueGrid,
        double exportRevenueSelf,
        double selfConsummated,
        double savings,
        double selfUsePercentage
) {

    @JsonIgnore
    public double totalImport() {
        return importGrid + importSelf;
    }

    @JsonIgnore
    public double totalExport() {
        return exportGrid + exportSelf;
    }

    @JsonIgnore
    public double totalImportCost() {
        return importCostGrid + importCostSelf;
    }

    @JsonIgnore
    public double totalExportRevenue() {
        return exportRevenueGrid + exportRevenueSelf;
    }

    /** Revenue minus cost plus what the own production saved. */
    @JsonIgnore
    public double profitLoss() {
        return totalExportRevenue() - totalImportCost() + savings;
    }

    public SummaryRow withSecondSupply(double exportRevenueSelf, double importCostSelf) {
        return new SummaryRow(date, yield, consumption, exportPriceGrid, importGrid, importSelf, importCostGrid, importCostSelf,
                exportGrid, exportSelf, exportRevenueGrid, exportRevenueSelf, selfConsummated, savings, selfUsePercentage);
    }

    /** Sums the rows per period (the self-use rate is averaged, the price only where asked). */
    public static List<SummaryRow> aggregate(List<SummaryRow> rows, Granularity granularity) {
        return rows.stream()
                .collect(Collectors.groupingBy(r -> granularity.classifier.apply(r.date())))
                .entrySet().stream()
                .map(entry -> {
                    List<SummaryRow> group = entry.getValue();
                    ToDoubleFunction<ToDoubleFunction<SummaryRow>> sum = f -> group.stream().mapToDouble(f).sum();
                    return new SummaryRow(
                            entry.getKey(),
                            sum.applyAsDouble(SummaryRow::yield),
                            sum.applyAsDouble(SummaryRow::consumption),
                            granularity.priceAveraged ? group.stream().mapToDouble(SummaryRow::exportPriceGrid).average().orElse(0) : 0,
                            sum.applyAsDouble(SummaryRow::importGrid),
                            sum.applyAsDouble(SummaryRow::importSelf),
                            sum.applyAsDouble(SummaryRow::importCostGrid),
                            sum.applyAsDouble(SummaryRow::importCostSelf),
                            sum.applyAsDouble(SummaryRow::exportGrid),
                            sum.applyAsDouble(SummaryRow::exportSelf),
                            sum.applyAsDouble(SummaryRow::exportRevenueGrid),
                            sum.applyAsDouble(SummaryRow::exportRevenueSelf),
                            sum.applyAsDouble(SummaryRow::selfConsummated),
                            sum.applyAsDouble(SummaryRow::savings),
                            group.stream().mapToDouble(SummaryRow::selfUsePercentage).average().orElse(0));
                })
                .sorted(Comparator.comparing(SummaryRow::date))
                .toList();
    }

    public enum Granularity {
        HOUR(dt -> dt.truncatedTo(ChronoUnit.HOURS), true),
        DAY(dt -> dt.toLocalDate().atStartOfDay(), false),
        MONTH(dt -> YearMonth.from(dt).atDay(1).atStartOfDay(), false),
        YEAR(dt -> dt.toLocalDate().withDayOfYear(1).atStartOfDay(), false);

        private final Function<LocalDateTime, LocalDateTime> classifier;
        private final boolean priceAveraged;

        Granularity(Function<LocalDateTime, LocalDateTime> classifier, boolean priceAveraged) {
            this.classifier = classifier;
            this.priceAveraged = priceAveraged;
        }
    }
}
