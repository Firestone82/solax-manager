package me.firestone82.solaxmanager.report.source;

import me.firestone82.solaxmanager.report.model.InverterEntry;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SolaxPortalScraperTest {

    @Test
    void anExportWithoutTheFirstDayOfTheMonthIsCaught() {
        List<InverterEntry> fromTheSecond = List.of(new InverterEntry(LocalDateTime.of(2026, 11, 2, 0, 5), 0, 0, 0, 0));
        List<InverterEntry> whole = List.of(new InverterEntry(LocalDateTime.of(2026, 11, 1, 0, 5), 0, 0, 0, 0));

        assertThat(SolaxPortalScraper.missingFirstDay(fromTheSecond, YearMonth.of(2026, 11))).contains(LocalDate.of(2026, 11, 1));
        assertThat(SolaxPortalScraper.missingFirstDay(whole, YearMonth.of(2026, 11))).isEmpty();
    }

    @Test
    void theCezExportNumbersKeepTheirSignAndDecimals() {
        assertThat(CezScraper.number("-1 305 Kč")).isEqualTo(-1305);
        assertThat(CezScraper.number("97,21 €")).isEqualTo(97.21);
    }
}
