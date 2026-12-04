package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReportFilesTest {

    @TempDir
    Path dir;

    @Test
    void readsTheCachesSolaxStatisticsWrote() throws Exception {
        Path csv = dir.resolve("solax/2026/consumption_2026-11.csv");
        Files.createDirectories(csv.getParent());
        Files.writeString(csv, "dateTime,yieldMWh,exportMWh,consumptionMWh,importMWh\r\n2026-11-01 00:05,0.0,0.0,8.0E-5,8.0E-5\r\n");

        ReportFiles files = new ReportFiles(TestReports.properties(dir.toString()));

        assertThat(files.readInverter(YearMonth.of(2026, 11)).orElseThrow())
                .containsExactly(new InverterEntry(LocalDateTime.of(2026, 11, 1, 0, 5), 0, 0, 8.0E-5, 8.0E-5));
        assertThat(files.readMeter(YearMonth.of(2026, 11))).isEmpty();
    }

    @Test
    void writesWhatItReads() {
        ReportFiles files = new ReportFiles(TestReports.properties(dir.toString()));
        List<MeterEntry> rows = List.of(new MeterEntry(LocalDateTime.of(2026, 10, 1, 0, 15), 0.02, 1.5));

        files.writeMeter(YearMonth.of(2026, 10), rows);

        assertThat(dir.resolve("cez/2026/electricity_2026-10.csv")).exists();
        assertThat(files.readMeter(YearMonth.of(2026, 10)).orElseThrow()).isEqualTo(rows);
    }

    @Test
    void movesMonthlyFilesIntoTheirYearAndListsTheSummaries() throws Exception {
        Files.createDirectories(dir.resolve("summary"));
        Files.writeString(dir.resolve("summary/summary_2025-09.json"), "{}");
        Files.createDirectories(dir.resolve("summary/2026"));
        Files.writeString(dir.resolve("summary/2026/summary_2026-01.json"), "{}");

        ReportFiles files = new ReportFiles(TestReports.properties(dir.toString()));

        assertThat(dir.resolve("summary/2025/summary_2025-09.json")).exists();
        assertThat(files.summaryMonths()).containsExactly(YearMonth.of(2025, 9), YearMonth.of(2026, 1));
    }
}
