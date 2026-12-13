package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.excel.SummaryExcelExporter;
import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.MonthSummary;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import me.firestone82.solaxmanager.report.model.SummaryRow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SecondSupplyReportTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth DECEMBER = NOVEMBER.plusMonths(1);
    private final ReportProperties.Tariff tariff = TestReports.tariff();
    private final ReportCalculator calculator = new ReportCalculator(tariff);

    @Test
    void decemberBillsDayAndNightSeparatelyAndPaysForAllExport() {
        var summary = sample(DECEMBER, 3);

        assertThat(summary.quarterHourly().getFirst().importCostSelf()).isCloseTo(3.50, within(1e-9));
        assertThat(summary.quarterHourly().getLast().importCostSelf()).isCloseTo(10.00, within(1e-9));
        assertThat(summary.daily().getFirst().importCostSelf()).isCloseTo(13.50, within(1e-9));
        assertThat(summary.total().importCostSelf()).isCloseTo(13.50, within(1e-9));
        assertThat(summary.daily().getFirst().exportRevenueSelf()).isCloseTo(1.95, within(1e-9));
        assertThat(summary.total().exportRevenueSelf()).isCloseTo(1.95, within(1e-9));
    }

    @Test
    void onlyNovemberChargesForImportAboveExport() {
        var november = sample(NOVEMBER, 1);
        assertThat(november.total().importCostSelf()).isCloseTo(3 * 1.1 + 2 * 4.5, within(1e-9));
        assertThat(november.total().exportRevenueSelf()).isZero();

        var december = sample(DECEMBER, 1);
        assertThat(december.total().importCostSelf()).isCloseTo(13.50, within(1e-9));
        assertThat(december.total().exportRevenueSelf()).isCloseTo(0.65, within(1e-9));
        assertThat(MonthSummary.overflowSurcharge(december.total(), tariff.second(DECEMBER))).isZero();
        assertThat(tariff.second(DECEMBER.plusMonths(1))).isEqualTo(tariff.second(DECEMBER));
    }

    @Test
    void yearlyExcelSumsTheTwoSettledContracts(@TempDir Path temp) throws Exception {
        var november = sample(NOVEMBER, 1);
        var december = sample(DECEMBER, 3);
        Path file = temp.resolve("summary.xlsx");
        new SummaryExcelExporter().export(december, List.of(november.total()), file);

        try (var input = Files.newInputStream(file); var book = new XSSFWorkbook(input)) {
            var year = book.getSheet("Yearly").getRow(1);
            assertThat(year.getCell(9).getNumericCellValue()).isCloseTo(12.30 + 13.50, within(1e-9));
            assertThat(year.getCell(16).getNumericCellValue()).isCloseTo(1.95, within(1e-9));
        }
    }

    private MonthSummary sample(YearMonth month, double export) {
        return MonthSummary.of(month, List.of(
                row(month.atDay(1).atTime(2, 0), 1, 0),
                row(month.atDay(1).atTime(12, 0), 2, export)
        ), tariff.second(month));
    }

    private SummaryRow row(LocalDateTime quarter, double imported, double exported) {
        return calculator.row(quarter, new MeterEntry(quarter, 0, 0),
                new InverterEntry(quarter, 0, exported / 1000, imported / 1000, imported / 1000),
                new SpotPrice(quarter, 0, 0));
    }
}
