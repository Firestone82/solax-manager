package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.mail.ReportMailerAccess;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportMailerTest {

    @Test
    void fillsTheCzechTemplateWithCzechNumbersAndTheBestDays() {
        Map<String, Object> variables = new java.util.HashMap<>(Map.of(
                "date", YearMonth.of(2026, 11), "year", 2026, "consumption", 473.0, "yield", 330.5,
                "bestExportDays", List.of(Map.of("rank", 1, "day", LocalDate.of(2026, 11, 7), "export", 12.5, "revenue", 40.25, "price", 3.22))));

        var email = ReportMailerAccess.render("energy-report-cs.html", variables);

        assertThat(email.subject()).isEqualTo("FVE - Měsíční přehled za 2026-11");
        assertThat(email.html()).contains("330,5").contains("12,5 kWh").contains("7. 11. 2026").doesNotContain("{{bestExportDays}}");
        assertThat(email.html()).doesNotContain("Tento měsíc nebyla do sítě dodána žádná energie.");
    }

    @Test
    void bothLanguagesKeepTheFinancialsAndOnlyShowTheSurchargeForLegacyContracts() {
        for (String template : List.of("energy-report.html", "energy-report-cs.html")) {
            Map<String, Object> variables = new java.util.HashMap<>(Map.of(
                    "importCostSelf", 13.5, "exportRevenueSelf", 1.95, "overflowPrice", 4.5));
            String label = template.contains("-cs") ? "Přirážka druhé přípojky" : "Second supply surcharge";
            variables.put("showSecondSurcharge", true);
            assertThat(ReportMailerAccess.render(template, variables).html()).contains(label);
            variables.put("showSecondSurcharge", false);
            var december = ReportMailerAccess.render(template, variables).html();
            assertThat(december).doesNotContain(label, "{{overflowPrice}}", "{{#showSecondSurcharge}}");
            assertThat(december).contains(template.contains("-cs") ? "13,5 Kč" : "13.5 CZK");
        }
    }

    @Test
    void anErrorIsEscaped() {
        var email = ReportMailerAccess.render("report-error.html", Map.of("date", YearMonth.of(2026, 11), "message", "<b>login</b> failed", "details", "at x"));

        assertThat(email.subject()).isEqualTo("FVE - Monthly report of 2026-11 failed");
        assertThat(email.html()).contains("&lt;b&gt;login&lt;/b&gt; failed");
    }
}
