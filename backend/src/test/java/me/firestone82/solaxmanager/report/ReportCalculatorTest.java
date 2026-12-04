package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.MonthSummary;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import me.firestone82.solaxmanager.report.model.SummaryRow;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ReportCalculatorTest {

    private final ReportCalculator calculator = new ReportCalculator(TestReports.tariff());

    @Test
    void theMeterSplitsTheInvertersCountersBetweenTheGridAndTheSecondSupply() {
        LocalDateTime noon = LocalDateTime.of(2026, 11, 3, 12, 0);
        // ČEZ: 2 kW average over the quarter = 0.5 kWh exported; stamped with the END of the quarter
        List<MeterEntry> meter = List.of(new MeterEntry(noon.plusMinutes(15), 0.4, 2.0));
        // SolaX: three 5 minute intervals, stamped with their ends, MWh
        List<InverterEntry> inverter = List.of(
                new InverterEntry(noon.plusMinutes(5), 0.0004, 0.0003, 0.0001, 0.0001),
                new InverterEntry(noon.plusMinutes(10), 0.0004, 0.0003, 0.0001, 0.0001),
                new InverterEntry(noon.plusMinutes(15), 0.0004, 0.0003, 0.0001, 0.0001));
        List<SpotPrice> prices = List.of(new SpotPrice(noon, 3000, 120));

        List<SummaryRow> rows = calculator.quarterHours(MeterEntry.quarterHourly(meter), InverterEntry.quarterHourly(inverter), prices);

        assertThat(rows).hasSize(1);
        SummaryRow r = rows.getFirst();
        assertThat(r.date()).isEqualTo(noon);
        assertThat(r.yield()).isCloseTo(1.2, within(1e-9));
        assertThat(r.importGrid()).isCloseTo(0.1, within(1e-9));
        assertThat(r.importSelf()).isCloseTo(0.2, within(1e-9));
        assertThat(r.exportGrid()).isCloseTo(0.5, within(1e-9));
        assertThat(r.exportSelf()).isCloseTo(0.4, within(1e-9));
        // spot 3 CZK/kWh minus the 2026 fee 0.35
        assertThat(r.exportRevenueGrid()).isCloseTo(0.5 * (3 - 0.35), within(1e-9));
        assertThat(r.importCostGrid()).isCloseTo(0.1 * 7.5, within(1e-9));
        // the second supply's day price at noon
        assertThat(r.importCostSelf()).isCloseTo(0.2 * 2.1, within(1e-9));
    }

    @Test
    void beforeExportStartedTheInverterStandsForTheGridAndNothingIsPaid() {
        LocalDateTime night = LocalDateTime.of(2024, 6, 1, 1, 15);
        List<MeterEntry> meter = List.of(new MeterEntry(night.plusMinutes(15), 0, 0));
        List<InverterEntry> inverter = List.of(new InverterEntry(night.plusMinutes(5), 0, 0.0002, 0.0003, 0.0003));
        // hourly price of an older month stands for its quarters
        List<SpotPrice> prices = List.of(new SpotPrice(night.withMinute(0), 2000, 80));

        SummaryRow r = calculator.quarterHours(MeterEntry.quarterHourly(meter), InverterEntry.quarterHourly(inverter), prices).getFirst();

        assertThat(r.importGrid()).isCloseTo(0.3, within(1e-9));
        assertThat(r.importSelf()).isZero();
        assertThat(r.exportGrid()).isCloseTo(0.2, within(1e-9));
        assertThat(r.exportRevenueGrid()).isZero();
        assertThat(r.exportPriceGrid()).isCloseTo(2.0, within(1e-9));
    }

    @Test
    void theSecondSupplyIsSettledPerDayAndTheMonthPaysForTakingMoreThanItSent() {
        LocalDateTime day = LocalDateTime.of(2026, 11, 3, 10, 0);
        SummaryRow quarter = new SummaryRow(day, 0, 10, 0, 0, 6, 0, 6 * 2.1, 0, 2, 0, 0, 4, 30, 40);

        MonthSummary summary = MonthSummary.of(java.time.YearMonth.of(2026, 11), List.of(quarter), TestReports.second());

        // a day row is dated midnight - the night price
        assertThat(summary.daily().getFirst().importCostSelf()).isCloseTo(6 * 1.1, within(1e-9));
        // 4 kWh more taken than sent, at the surcharge
        assertThat(summary.total().importCostSelf()).isCloseTo(6 * 1.1 + 4 * 4.5, within(1e-9));
        assertThat(MonthSummary.overflowSurcharge(summary.total(), TestReports.second())).isCloseTo(18, within(1e-9));
        assertThat(summary.total().exportRevenueSelf()).isZero();
    }

    @Test
    void energySentToTheSecondSupplyAboveWhatWasTakenIsPaid() {
        SummaryRow day = new SummaryRow(LocalDateTime.of(2026, 7, 1, 0, 0), 0, 0, 0, 0, 1, 0, 0, 0, 5, 0, 0, 0, 0, 0);
        SummaryRow settled = MonthSummary.settle(List.of(day), TestReports.second(), true).getFirst();
        assertThat(settled.exportRevenueSelf()).isCloseTo(4 * 3.0, within(1e-9));
        assertThat(settled.importCostSelf()).isCloseTo(1.1, within(1e-9));
    }

    @Test
    void nightHoursFollowTheRanges() {
        ReportProperties.Second second = TestReports.second();
        assertThat(List.of(0, 5, 19, 21)).allMatch(second::isNight);
        assertThat(List.of(6, 12, 18, 22, 23)).noneMatch(second::isNight);
    }

    @Test
    void aQuarterWithoutThePriceIsLeftOut() {
        LocalDateTime t = LocalDateTime.of(2026, 11, 3, 12, 0);
        Map<LocalDateTime, MeterEntry> meter = Map.of(t, new MeterEntry(t, 0, 0));
        Map<LocalDateTime, InverterEntry> inverter = Map.of(t, new InverterEntry(t, 0, 0, 0, 0));
        assertThat(calculator.quarterHours(meter, inverter, List.of())).isEmpty();
    }
}
