package me.firestone82.solaxmanager.report;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;

/**
 * The monthly report: on the first day of a month the previous one is put together from the
 * ČEZ meter, the SolaX portal and the spot prices, exported to {@code directory} and mailed.
 *
 * @param enabled   whether the report is made on schedule (it can always be run from the dashboard)
 * @param cron      when, in the installation's zone
 * @param directory where the downloaded data and the exported summaries live, a folder per
 *                  source and year (the same layout SolaxStatistics used, so its data can be
 *                  copied in)
 */
@ConfigurationProperties("report")
public record ReportProperties(
        boolean enabled,
        String cron,
        String directory,
        Browser browser,
        SolaxPortal solaxPortal,
        Cez cez,
        Ote ote,
        Tariff tariff,
        Mail mail
) {

    /**
     * Chrome, which logs in to the SolaX and ČEZ portals.
     *
     * @param binary Chrome or Chromium executable, empty for the one Selenium finds
     * @param driver chromedriver executable, empty to let Selenium Manager fetch one (a
     *               Raspberry Pi needs the distribution's chromium-driver)
     */
    public record Browser(String binary, String driver) {
    }

    /**
     * The SolaX Cloud web portal - its 5 minute history export is what the API does not give.
     *
     * @param headless run Chrome without a window (SolaxStatistics ran this portal with one)
     */
    public record SolaxPortal(String url, String username, String password, boolean headless) {
    }

    /**
     * ČEZ Distribuce PND portal with the quarter-hour readings of the metered connection.
     *
     * @param headless run Chrome without a window
     * @param dataFrom the first month the portal has data for; earlier months count as zero
     */
    public record Cez(String portalUrl, String exportUrl, long meterId, String username, String password, boolean headless, YearMonth dataFrom) {
    }

    /** Day pages with the quarter-hour spot prices: {baseUrl}/denni-ceny/{yyyy-MM-dd}. */
    public record Ote(String baseUrl) {
    }

    /**
     * @param importPrice price of a kWh from the metered grid, CZK; 0 means the spot price
     * @param exportSince the first month export to the grid was possible
     * @param exportFees  fee deducted from the spot price of each exported kWh, each one from its
     *                    month until the next takes over
     * @param second        the historical tariff for the second supply ("self" in the exports)
     * @param secondPeriods subsequent contracts for that supply, selected by report month
     */
    public record Tariff(double importPrice, YearMonth exportSince, List<DatedPrice> exportFees,
                         Second second, List<SecondPeriod> secondPeriods) {

        public Second second(YearMonth month) {
            if (secondPeriods == null) return second;
            return secondPeriods.stream()
                    .filter(period -> !period.from().isAfter(month))
                    .max(Comparator.comparing(SecondPeriod::from))
                    .map(SecondPeriod::tariff)
                    .orElse(second);
        }

        /** The fee in force in the month: the latest one that does not start after it. */
        public double exportFee(YearMonth month) {
            return exportFees.stream()
                    .filter(fee -> !fee.from().isAfter(month))
                    .max(Comparator.comparing(DatedPrice::from))
                    .map(DatedPrice::price)
                    .orElseThrow(() -> new IllegalStateException(
                            "Pro " + month + " není nastavený poplatek za dodávku (report.tariff.export-fees)"));
        }
    }

    public record DatedPrice(YearMonth from, double price) {
    }

    public record SecondPeriod(YearMonth from, Second tariff) {
    }

    /**
     * A second-supply contract: day/night import, export compensation and optional legacy netting.
     *
     * @param nightHours hours with the night price, as ranges of whole hours: "0-6,19-22" is
     *                   00:00-05:59 and 19:00-21:59
     */
    public record Second(double dayPrice, double nightPrice, String nightHours, double exportPrice,
                         double overflowPrice, @DefaultValue("true") boolean netMetering) {

        public boolean hasOverflowSurcharge() {
            return netMetering && overflowPrice > 0;
        }

        public boolean isNight(int hour) {
            for (String range : nightHours.split(",")) {
                String[] bounds = range.trim().split("-");
                if (bounds.length == 2 && hour >= Integer.parseInt(bounds[0].trim()) && hour < Integer.parseInt(bounds[1].trim())) {
                    return true;
                }
            }
            return false;
        }

        public double importPrice(int hour) {
            return isNight(hour) ? nightPrice : dayPrice;
        }
    }

    /**
     * @param enabled         send the report (off: it is only exported)
     * @param recipients      who gets it, each in the template of their language
     * @param errorRecipients who is told when the report cannot be made; empty means the first
     *                        recipient
     * @param attempts        how many times an address is tried in all
     * @param retryDelay      the pause before the addresses that failed are tried again
     */
    public record Mail(boolean enabled, String sender, String senderName, List<Recipient> recipients, List<String> errorRecipients,
                       @DefaultValue("3") int attempts, @DefaultValue("30s") Duration retryDelay) {

        public List<Recipient> validRecipients() {
            return recipients == null ? List.of() : recipients.stream()
                    .filter(r -> r.address() != null && !r.address().isBlank())
                    .toList();
        }

        public List<String> errorAddresses() {
            List<String> listed = errorRecipients == null ? List.of() : errorRecipients.stream().filter(a -> a != null && !a.isBlank()).toList();
            if (!listed.isEmpty()) return listed;
            return validRecipients().stream().limit(1).map(Recipient::address).toList();
        }
    }

    /**
     * @param template a template from resources/report: energy-report.html (English) or
     *                 energy-report-cs.html (Czech)
     */
    public record Recipient(String address, String template) {
    }
}
