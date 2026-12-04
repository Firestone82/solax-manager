package me.firestone82.solaxmanager.report.source;

import me.firestone82.solaxmanager.report.model.SpotPrice;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OtePriceScraperTest {

    @Test
    void readsTheQuarterHoursOfADayPage() {
        String html = """
                <table id="prices">
                  <tr><th>Čas</th><th>Kč</th><th>€</th></tr>
                  <tr><td>0:00</td><td>2&nbsp;174 Kč</td><td>87,95 €</td></tr>
                  <tr><td>0:15</td><td>-1&nbsp;305 Kč</td><td>-52,10 €</td></tr>
                  <tr><td>0:15</td><td>9 Kč</td><td>1 €</td></tr>
                </table>""";

        assertThat(OtePriceScraper.parseDay(LocalDate.of(2026, 11, 1), html)).containsExactly(
                new SpotPrice(LocalDateTime.of(2026, 11, 1, 0, 0), 2174, 87.95),
                new SpotPrice(LocalDateTime.of(2026, 11, 1, 0, 15), -1305, -52.10));
    }

    @Test
    void aPageWithoutPricesFails() {
        assertThatThrownBy(() -> OtePriceScraper.parseDay(LocalDate.of(2026, 11, 1), "<p>Údržba</p>"))
                .hasMessageContaining("chybí tabulka");
    }
}
