package me.firestone82.solaxmanager.report.source;

import me.firestone82.solaxmanager.report.ReportException;
import me.firestone82.solaxmanager.report.ReportProperties;
import me.firestone82.solaxmanager.report.browser.BrowserRunner;
import me.firestone82.solaxmanager.report.browser.BrowserSession;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import org.openqa.selenium.By;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Downloads a month of quarter-hour readings of the metered connection from the ČEZ
 * Distribuce PND portal: logs in through the ČEZ login, then fetches the CSV export.
 * Taken over from SolaxStatistics.
 */
@Component
public class CezScraper {

    private static final Logger log = LoggerFactory.getLogger(CezScraper.class);

    private static final Duration LOGIN_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration URL_STABLE_DURATION = Duration.ofSeconds(3);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(60);

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");
    private static final Charset EXPORT_CHARSET = Charset.forName("ISO-8859-2");

    private static final String CAS_LOGIN_PATH = "/cas/login";
    // the OAuth handshake between the portal and the login - the portal session only exists after it
    private static final String OAUTH_PATH = "/oauth2/";

    private static final By USERNAME_INPUT = By.id("username");
    private static final By PASSWORD_INPUT = By.id("password");
    private static final By LOGIN_BUTTON = By.cssSelector("#fm1 button.loginBtn[type='submit']");
    private static final By LOGIN_ERROR_ALERT = By.cssSelector(".alert-danger");
    private static final By COOKIE_DECLINE_BUTTON = By.id("CybotCookiebotDialogBodyButtonDecline");

    private final BrowserRunner runner;
    private final ReportProperties.Cez properties;

    public CezScraper(BrowserRunner runner, ReportProperties properties) {
        this.runner = runner;
        this.properties = properties.cez();
    }

    public List<MeterEntry> scrape(YearMonth month) {
        if (properties.username() == null || properties.username().isBlank()) {
            throw new ReportException(ReportException.Step.METER, "Přihlášení do portálu ČEZ není nastavené (report.cez.username/password)");
        }
        log.info("Report | downloading ČEZ data for {} (meter {})", month, properties.meterId());
        return runner.run("CEZ", properties.headless(), ReportException.Step.METER, browser -> {
            login(browser);
            dismissCookieBanner(browser);
            Path downloaded = downloadExport(browser, month);
            return parseExport(downloaded, month);
        });
    }

    /**
     * Opens the portal, which sends a fresh browser to the ČEZ login, and logs in; afterwards
     * the browser is back on the portal with a session.
     */
    private void login(BrowserSession browser) throws InterruptedException {
        browser.navigate(properties.portalUrl());

        // an outage page would stay on the portal host, so only the login form counts as loaded
        try {
            browser.waitUntil(driver -> browser.findDisplayed(USERNAME_INPUT).isPresent());
        } catch (TimeoutException e) {
            throw new IllegalStateException("přihlašovací stránka ČEZ se nenačetla (titulek '%s')".formatted(browser.driver().getTitle()), e);
        }

        browser.type(USERNAME_INPUT, properties.username());
        browser.type(PASSWORD_INPUT, properties.password());
        browser.click(LOGIN_BUTTON);

        // wrong credentials keep the login page with an alert - fail on it instead of waiting for the timeout
        Optional<String> loginError;
        try {
            loginError = browser.waitUntil(driver -> {
                Optional<WebElement> alert = browser.findDisplayed(LOGIN_ERROR_ALERT);
                if (alert.isPresent()) {
                    return Optional.of(alert.get().getText().trim());
                }
                return isPortalUrl(driver.getCurrentUrl()) ? Optional.<String>empty() : null;
            }, LOGIN_TIMEOUT);
        } catch (TimeoutException e) {
            throw new IllegalStateException("přihlášení ČEZ se do %d s nevrátilo na portál".formatted(LOGIN_TIMEOUT.toSeconds()), e);
        }
        if (loginError.isPresent()) {
            throw new IllegalStateException("přihlášení ČEZ selhalo: " + loginError.get());
        }

        if (!browser.waitForStableUrl(URL_STABLE_DURATION, LOGIN_TIMEOUT)) {
            log.debug("Report | the ČEZ portal URL did not settle, continuing anyway");
        }
    }

    /** Declines the cookie banner when it is shown - it only covers the page in error screenshots. */
    private void dismissCookieBanner(BrowserSession browser) {
        try {
            browser.findDisplayed(COOKIE_DECLINE_BUTTON).ifPresent(browser::click);
        } catch (WebDriverException e) {
            log.debug("Report | cookie banner not dismissed: {}", e.getMessage());
        }
    }

    private Path downloadExport(BrowserSession browser, YearMonth month) throws IOException {
        String from = URLEncoder.encode(month.atDay(1).format(DATE_FORMATTER), StandardCharsets.UTF_8);
        String to = URLEncoder.encode(month.plusMonths(1).atDay(1).format(DATE_FORMATTER), StandardCharsets.UTF_8);
        String url = properties.exportUrl() + "?format=csv-simple&idAssembly=-1003&intervalFrom=" + from + "%2000%3A00&intervalTo=" + to
                + "%2000%3A00&electrometerId=" + properties.meterId();

        Set<Path> existing = browser.listDownloads();
        // the export is a download, the browser stays where it is
        browser.navigate(url);
        if (browser.currentUrl().contains(CAS_LOGIN_PATH)) {
            throw new IllegalStateException("export ČEZ přesměroval na přihlášení – relace není přihlášená");
        }

        Path downloaded = browser.waitForNewDownload(existing, DOWNLOAD_TIMEOUT)
                .orElseThrow(() -> new IllegalStateException("export ČEZ se do %d s nestáhl".formatted(DOWNLOAD_TIMEOUT.toSeconds())));
        if (isHtmlPage(downloaded)) {
            throw new IllegalStateException("export ČEZ je HTML stránka místo CSV");
        }
        return downloaded;
    }

    /** Parses the export and checks it holds the requested month, so a wrong export is not cached. */
    static List<MeterEntry> parseExport(Path file, YearMonth month) throws IOException {
        List<String> lines = Files.readAllLines(file, EXPORT_CHARSET);
        List<MeterEntry> entries = new ArrayList<>();
        // the first line is the header
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) continue;
            try {
                entries.add(parseRow(line));
            } catch (Exception e) {
                log.debug("Report | skipping ČEZ row {}: '{}' ({})", i + 1, line, e.getMessage());
            }
        }

        if (entries.isEmpty()) {
            throw new IllegalStateException("export ČEZ neobsahuje žádné řádky (%d řádků textu)".formatted(lines.size()));
        }
        // times mark the END of the quarter, so its start decides the month
        long inMonth = entries.stream().filter(e -> YearMonth.from(e.dateTime().minusMinutes(15)).equals(month)).count();
        if (inMonth == 0) {
            throw new IllegalStateException("export ČEZ neobsahuje data za " + month);
        }
        log.info("Report | {} ČEZ readings for {}", entries.size(), month);
        return entries;
    }

    /** The end of the interval; import; export. */
    private static MeterEntry parseRow(String line) {
        String[] parts = line.split(";");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].replace("\"", "").trim();
        }
        return new MeterEntry(LocalDateTime.parse(parts[0], DATE_TIME_FORMATTER), number(parts[1]), number(parts[3]));
    }

    static double number(String text) {
        String numeric = text.trim().replaceAll("[^\\d,.-]", "").replace(",", ".");
        if (numeric.isEmpty()) {
            throw new IllegalArgumentException("missing value");
        }
        return Double.parseDouble(numeric);
    }

    private boolean isPortalUrl(String url) {
        if (url == null || url.contains(OAUTH_PATH)) {
            return false;
        }
        try {
            return URI.create(properties.portalUrl()).getHost().equalsIgnoreCase(URI.create(url).getHost());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isHtmlPage(Path file) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(1024);
        }
        String text = new String(head, EXPORT_CHARSET).stripLeading().toLowerCase(Locale.ROOT);
        return text.startsWith("<") || text.contains("<html");
    }
}
