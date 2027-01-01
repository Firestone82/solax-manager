package me.firestone82.solaxmanager.report;

import java.time.Duration;
import java.time.YearMonth;
import java.util.List;

/** Report settings for unit tests: the tariff of the installation. */
final class TestReports {

    private TestReports() {
    }

    static ReportProperties.Second second() {
        return new ReportProperties.Second(2.1, 1.1, "0-6,19-22", 3.0, 4.5, true);
    }

    static ReportProperties.Tariff tariff() {
        return new ReportProperties.Tariff(7.5, YearMonth.of(2025, 2),
                List.of(new ReportProperties.DatedPrice(YearMonth.of(2025, 2), 0.5), new ReportProperties.DatedPrice(YearMonth.of(2026, 1), 0.35)),
                second(), List.of(new ReportProperties.SecondPeriod(YearMonth.of(2026, 12),
                        new ReportProperties.Second(5, 3.5, "0-6,19-22", 0.65, 0, false))));
    }

    static ReportProperties properties(String directory) {
        return new ReportProperties(false, "0 0 9 1 * *", directory,
                new ReportProperties.Browser("", ""),
                new ReportProperties.SolaxPortal("", "", "", true),
                new ReportProperties.Cez("", "", 0, "", "", true, YearMonth.of(2025, 1)),
                new ReportProperties.Ote("https://spotovaelektrina.cz"),
                tariff(),
                new ReportProperties.Mail(true, "fve@example.com", "Solax Manager",
                        List.of(new ReportProperties.Recipient("pavel@example.com", "energy-report.html"),
                                new ReportProperties.Recipient("rodina@example.com", "energy-report-cs.html")),
                        List.of(), 3, Duration.ZERO));
    }
}
