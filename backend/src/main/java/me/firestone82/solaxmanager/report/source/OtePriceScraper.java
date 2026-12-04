package me.firestone82.solaxmanager.report.source;

import me.firestone82.solaxmanager.report.ReportException;
import me.firestone82.solaxmanager.report.ReportProperties;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The day-ahead prices of a month, from the day pages of spotovaelektrina.cz (static HTML, no
 * browser needed). Taken over from SolaxStatistics.
 */
@Component
public class OtePriceScraper {

    private static final Logger log = LoggerFactory.getLogger(OtePriceScraper.class);

    // since 1 Oct 2025 the market trades quarter hours; older day pages repeat the hourly price
    private static final int QUARTERS_PER_DAY = 96;
    private static final int FETCH_ATTEMPTS = 3;
    private static final Duration RETRY_BACKOFF = Duration.ofSeconds(2);
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("H:mm");

    private final String dayPricesUrl;
    private final Clock clock;

    public OtePriceScraper(ReportProperties properties, Clock clock) {
        this.dayPricesUrl = properties.ote().baseUrl() + "/denni-ceny/";
        this.clock = clock;
    }

    /** Every quarter hour of the month up to today, dated by its start. A day that fails fails the month. */
    public List<SpotPrice> scrape(YearMonth month) {
        LocalDate first = month.atDay(1);
        // tomorrow's prices come at midday; a missing day would fail the whole month
        LocalDate last = Collections.min(List.of(month.atEndOfMonth(), LocalDate.now(clock)));
        if (last.isBefore(first)) {
            throw new ReportException(ReportException.Step.PRICES, "Ceny za " + month + " ještě nejsou – měsíc je v budoucnu");
        }

        List<SpotPrice> prices = new ArrayList<>(last.getDayOfMonth() * QUARTERS_PER_DAY);
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()) {
            for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
                prices.addAll(parseDay(day, fetch(client, day)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReportException(ReportException.Step.PRICES, "Stahování cen bylo přerušeno", e);
        } catch (ReportException e) {
            throw e;
        } catch (Exception e) {
            throw new ReportException(ReportException.Step.PRICES, "Spotové ceny za " + month + " nejde stáhnout: " + e.getMessage(), e);
        }
        log.info("Report | {} spot prices for {}", prices.size(), month);
        return prices;
    }

    private String fetch(HttpClient client, LocalDate day) throws IOException, InterruptedException {
        URI uri = URI.create(dayPricesUrl + day);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("User-Agent", "SolaxManager (monthly report; Java HttpClient)")
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();

        IOException failure = null;
        for (int attempt = 1; attempt <= FETCH_ATTEMPTS; attempt++) {
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    return response.body();
                }
                failure = new IOException("HTTP " + response.statusCode() + " z " + uri);
            } catch (IOException e) {
                failure = e;
            }
            if (attempt < FETCH_ATTEMPTS) {
                Thread.sleep(RETRY_BACKOFF.multipliedBy(attempt).toMillis());
            }
        }
        throw new IOException(uri + " se nepodařilo stáhnout ani na " + FETCH_ATTEMPTS + ". pokus", failure);
    }

    /**
     * The price table of a day page: the start of the quarter hour, the price in CZK/MWh
     * ("-1 305 Kč", a non-breaking space between thousands) and in EUR/MWh ("97,21 €").
     */
    static List<SpotPrice> parseDay(LocalDate day, String html) {
        Element table = Jsoup.parse(html).getElementById("prices");
        if (table == null) {
            throw new IllegalStateException("na stránce cen pro " + day + " chybí tabulka");
        }

        Map<LocalTime, SpotPrice> prices = new LinkedHashMap<>();
        for (Element row : table.select("tr:has(td)")) {
            Elements cells = row.select("td");
            if (cells.size() < 3) continue;
            try {
                LocalTime time = LocalTime.parse(cells.get(0).text().trim(), TIME_FORMATTER);
                double czk = CezScraper.number(cells.get(1).text());
                double eur = CezScraper.number(cells.get(2).text());
                // looked up by time later - a repeated time must not appear twice
                prices.putIfAbsent(time, new SpotPrice(day.atTime(time), czk, eur));
            } catch (DateTimeParseException | IllegalArgumentException e) {
                log.warn("Report | skipping a price row of {}: '{}'", day, row.text());
            }
        }
        if (prices.isEmpty()) {
            throw new IllegalStateException("stránka cen pro " + day + " žádné ceny neuvádí");
        }
        if (prices.size() != QUARTERS_PER_DAY) {
            log.warn("Report | {} prices for {} instead of {}", prices.size(), day, QUARTERS_PER_DAY);
        }
        return new ArrayList<>(prices.values());
    }
}
