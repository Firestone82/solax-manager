package me.firestone82.solaxmanager.report.source;

import me.firestone82.solaxmanager.report.ReportException;
import me.firestone82.solaxmanager.report.ReportProperties;
import me.firestone82.solaxmanager.report.browser.BrowserRunner;
import me.firestone82.solaxmanager.report.browser.BrowserSession;
import me.firestone82.solaxmanager.report.model.InverterEntry;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Exports a month of the 5 minute history from the SolaX Cloud web portal (the open API has no
 * such history): logs in, asks the plant list for an export of the month, waits for it in the
 * export records and downloads the Excel file. Taken over from SolaxStatistics.
 */
@Component
public class SolaxPortalScraper {

    private static final Logger log = LoggerFactory.getLogger(SolaxPortalScraper.class);

    private static final Duration LOGIN_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration URL_STABLE_DURATION = Duration.ofSeconds(3);
    private static final Duration EXPORT_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration EXPORT_POLL_INTERVAL = Duration.ofSeconds(10);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(60);
    private static final int DATE_RANGE_ATTEMPTS = 3;
    private static final int PLANT_LIST_ATTEMPTS = 3;
    private static final int EXPORT_ATTEMPTS = 2;

    private static final DateTimeFormatter EXPORT_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final String PLANT_LIST_ROUTE = "#/plant-list";
    private static final String EXPORT_COMPLETED_STATUS = "Export completed";

    private static final By USERNAME_INPUT = By.cssSelector("#app .right-block .main-login input.arco-input[type='text']");
    private static final By PASSWORD_INPUT = By.cssSelector("#app .right-block .main-login input[type='password']");
    private static final By AGREEMENT_CHECKBOX = By.id("agreeMent");
    private static final By AGREEMENT_CHECKBOX_ICON = By.cssSelector("#agreeMent .arco-checkbox-icon-hover");
    private static final By AGREEMENT_CHECKBOX_INPUT = By.cssSelector("#agreeMent > input");
    private static final By LOGIN_BUTTON = By.cssSelector("#app .right-block .main-login .submit-button");
    private static final By PRIVACY_DIALOG_CONFIRM_BUTTON = By.cssSelector(".privacy-dialog .arco-modal-footer button.arco-btn-primary");

    // header buttons are matched by their icon, hidden buttons shift the nth-child positions
    private static final By EXPORT_RECORDS_BUTTON = By.xpath("//*[@id='container']//div[contains(@class,'header-right')]//button[.//i[contains(@class,'icon-export')]]");
    private static final By EXPORT_BUTTON = By.xpath("//*[@id='container']//div[contains(@class,'header-right')]//button[.//i[contains(@class,'icon-daochu')]]");

    // drawers and modals are appended to <body>, their position there is not stable
    private static final By EXPORT_DRAWER = By.xpath("//div[contains(@class,'arco-drawer-container')]/div[contains(concat(' ', normalize-space(@class), ' '), ' arco-drawer ')][.//*[@id='time']]");
    private static final By EXPORT_DATE_INPUTS = By.cssSelector("#time .arco-picker-input > input");
    private static final By EXPORT_CONFIRM_BUTTON = By.cssSelector(".arco-drawer-footer button.arco-btn-primary");

    private static final By EXPORT_RECORDS_TABLE = By.cssSelector(".arco-modal-container .export-record-spin");
    private static final By EXPORT_RECORDS_LOADING = By.cssSelector(".arco-modal-container .export-record-spin.arco-spin-loading, .arco-modal-container .export-record-spin .arco-spin-loading");
    private static final By EXPORT_RECORD_ROWS = By.cssSelector(".arco-table-body tbody > tr.arco-table-tr:not(.arco-table-tr-empty)");
    private static final By EXPORT_RECORD_STATUS = By.cssSelector("td:nth-child(8)");
    private static final By EXPORT_RECORD_DOWNLOAD = By.cssSelector("td:nth-child(9) > span > span > span > div > div:nth-child(2)");

    private final BrowserRunner runner;
    private final ReportProperties.SolaxPortal properties;
    private final Clock clock;

    public SolaxPortalScraper(BrowserRunner runner, ReportProperties properties, Clock clock) {
        this.runner = runner;
        this.properties = properties.solaxPortal();
        this.clock = clock;
    }

    public List<InverterEntry> scrape(YearMonth month) {
        if (properties.username() == null || properties.username().isBlank()) {
            throw new ReportException(ReportException.Step.INVERTER, "Přihlášení do portálu SolaX není nastavené (report.solax-portal.username/password)");
        }
        log.info("Report | exporting the SolaX history for {}", month);
        return runner.run("SolaX", properties.headless(), ReportException.Step.INVERTER, browser -> {
            String appBaseUrl = login(browser);
            for (int attempt = 1; ; attempt++) {
                requestExport(browser, appBaseUrl, month);
                WebElement record = waitForCompletedExport(browser, appBaseUrl);
                Path downloaded = download(browser, record);
                List<InverterEntry> entries = parseExport(downloaded, month);
                // the range picker once exported a month without its first day - the export is asked for again then
                Optional<LocalDate> missing = missingFirstDay(entries, month);
                if (missing.isEmpty()) {
                    return entries;
                }
                if (attempt >= EXPORT_ATTEMPTS) {
                    throw new IllegalStateException("export SolaX ani na %d. pokus neobsahuje %s".formatted(attempt, missing.get()));
                }
                log.warn("Report | the SolaX export lacks {}, exporting again", missing.get());
            }
        });
    }

    /** Logs in through the user centre and returns the base URL of the application it redirects to. */
    private String login(BrowserSession browser) throws InterruptedException {
        browser.navigate(properties.url());
        browser.type(USERNAME_INPUT, properties.username());
        browser.type(PASSWORD_INPUT, properties.password());
        ensureAgreementChecked(browser);
        browser.click(LOGIN_BUTTON);

        // e.g. https://global.solaxcloud.com/blue/#/overview?stationId=... - host and path differ between accounts
        try {
            browser.waitUntil(driver -> isApplicationUrl(driver.getCurrentUrl()), LOGIN_TIMEOUT);
        } catch (TimeoutException e) {
            throw new IllegalStateException("přihlášení SolaX nepřesměrovalo do aplikace – zkontrolujte přihlašovací údaje", e);
        }
        // the application keeps redirecting while it starts; anything done before it settles is overridden
        browser.waitForStableUrl(URL_STABLE_DURATION, LOGIN_TIMEOUT);

        String url = browser.currentUrl();
        return url.substring(0, url.indexOf('#'));
    }

    private static boolean isApplicationUrl(String url) {
        return url != null && url.contains("#/") && !url.contains("/user-center") && !url.contains("#/login");
    }

    private void ensureAgreementChecked(BrowserSession browser) {
        if (isChecked(browser.waitForPresent(AGREEMENT_CHECKBOX))) {
            return;
        }
        // the middle of the label is the privacy policy link and the input has no size - the icon it is
        browser.click(AGREEMENT_CHECKBOX_ICON);
        try {
            browser.waitUntil(driver -> isChecked(driver.findElement(AGREEMENT_CHECKBOX)), Duration.ofSeconds(2));
        } catch (TimeoutException e) {
            browser.jsClick(browser.driver().findElement(AGREEMENT_CHECKBOX_INPUT));
            browser.waitUntil(driver -> isChecked(driver.findElement(AGREEMENT_CHECKBOX)));
        }
    }

    private static boolean isChecked(WebElement checkbox) {
        String classes = checkbox.getDomAttribute("class");
        return classes != null && classes.contains("arco-checkbox-checked");
    }

    private void requestExport(BrowserSession browser, String appBaseUrl, YearMonth month) throws InterruptedException {
        LocalDate from = month.atDay(1);
        // future days are disabled in the picker
        LocalDate to = Collections.min(List.of(month.atEndOfMonth(), LocalDate.now(clock)));
        log.debug("Report | SolaX export range {} - {}", from, to);

        openPlantList(browser, appBaseUrl);
        browser.click(EXPORT_BUTTON);
        WebElement drawer = browser.waitForVisible(EXPORT_DRAWER);
        fillDateRange(browser, drawer, from, to);
        browser.click(drawer.findElement(EXPORT_CONFIRM_BUTTON));

        try {
            browser.waitUntil(ExpectedConditions.invisibilityOfElementLocated(EXPORT_DRAWER));
        } catch (TimeoutException e) {
            throw new IllegalStateException("panel exportu se po potvrzení nezavřel – export nebyl zadán", e);
        }
        browser.pause(2000, "the export task to be registered");
    }

    private void fillDateRange(BrowserSession browser, WebElement drawer, LocalDate from, LocalDate to) throws InterruptedException {
        String fromText = from.format(EXPORT_DATE_FORMATTER);
        String toText = to.format(EXPORT_DATE_FORMATTER);

        // the range picker swaps the dates when the typed start is after the current end - typing both again fixes it
        for (int attempt = 1; ; attempt++) {
            List<WebElement> inputs = browser.waitUntil(driver -> {
                List<WebElement> found = drawer.findElements(EXPORT_DATE_INPUTS);
                return found.size() >= 2 ? found : null;
            });
            String shownFrom = inputs.get(0).getDomProperty("value");
            String shownTo = inputs.get(1).getDomProperty("value");
            if (fromText.equals(shownFrom) && toText.equals(shownTo)) {
                log.debug("Report | SolaX export range set to {} - {} (attempt {})", shownFrom, shownTo, attempt);
                return;
            }
            if (attempt > DATE_RANGE_ATTEMPTS) {
                throw new IllegalStateException("rozsah exportu nejde nastavit na %s – %s, výběr ukazuje %s – %s".formatted(fromText, toText, shownFrom, shownTo));
            }
            typeDate(browser, inputs.get(0), fromText);
            typeDate(browser, drawer.findElements(EXPORT_DATE_INPUTS).get(1), toText);
        }
    }

    private void typeDate(BrowserSession browser, WebElement input, String date) throws InterruptedException {
        browser.click(input);
        // select the text so typing replaces it; emptying the input makes the picker restore the previous date
        browser.executeScript("arguments[0].focus(); arguments[0].select();", input);
        new Actions(browser.driver()).sendKeys(date).sendKeys(Keys.ENTER).perform();
        browser.pause(300, "after typing a date");
    }

    private WebElement waitForCompletedExport(BrowserSession browser, String appBaseUrl) throws InterruptedException {
        long deadline = System.nanoTime() + EXPORT_TIMEOUT.toNanos();
        while (true) {
            // reload, so the export records are loaded again
            openPlantList(browser, appBaseUrl);
            browser.click(EXPORT_RECORDS_BUTTON);

            Optional<WebElement> latest = latestExportRecord(browser);
            if (latest.isPresent()) {
                String status = latest.get().findElement(EXPORT_RECORD_STATUS).getText().trim();
                log.debug("Report | SolaX export status '{}'", status);
                if (EXPORT_COMPLETED_STATUS.equalsIgnoreCase(status)) {
                    return latest.get();
                }
                if (status.toLowerCase(Locale.ROOT).contains("fail")) {
                    throw new IllegalStateException("export SolaX selhal se stavem '" + status + "'");
                }
            }
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException("export SolaX nebyl hotový do %d s".formatted(EXPORT_TIMEOUT.toSeconds()));
            }
            browser.pause(EXPORT_POLL_INTERVAL.toMillis(), "before polling the export again");
        }
    }

    private Optional<WebElement> latestExportRecord(BrowserSession browser) throws InterruptedException {
        WebElement table = browser.waitForVisible(EXPORT_RECORDS_TABLE);
        browser.pause(500, "the export records to start loading");
        browser.waitUntil(driver -> driver.findElements(EXPORT_RECORDS_LOADING).isEmpty());
        return table.findElements(EXPORT_RECORD_ROWS).stream().findFirst();
    }

    private Path download(BrowserSession browser, WebElement record) {
        Set<Path> existing = browser.listDownloads();
        browser.click(browser.waitForClickable(record.findElement(EXPORT_RECORD_DOWNLOAD)));
        return browser.waitForNewDownload(existing, DOWNLOAD_TIMEOUT)
                .orElseThrow(() -> new IllegalStateException("soubor exportu SolaX se do %d s nestáhl".formatted(DOWNLOAD_TIMEOUT.toSeconds())));
    }

    /** Opens (or reloads) the plant list; retried, the application may redirect to the overview while loading. */
    private void openPlantList(BrowserSession browser, String appBaseUrl) throws InterruptedException {
        String url = appBaseUrl + PLANT_LIST_ROUTE;
        for (int attempt = 1; attempt <= PLANT_LIST_ATTEMPTS; attempt++) {
            if (browser.currentUrl().contains(PLANT_LIST_ROUTE)) {
                browser.reload();
            } else {
                browser.navigate(url);
            }
            if (waitForPlantList(browser)) {
                return;
            }
            browser.pause(2000, "the application to settle before opening the plant list again");
        }
        throw new IllegalStateException("seznam elektráren nejde otevřít");
    }

    private boolean waitForPlantList(BrowserSession browser) {
        Optional<WebElement> button = browser.waitUntil(driver -> {
            String url = driver.getCurrentUrl();
            if (url == null || !url.contains(PLANT_LIST_ROUTE)) {
                return Optional.empty();
            }
            WebElement clickable = ExpectedConditions.elementToBeClickable(EXPORT_RECORDS_BUTTON).apply(driver);
            return clickable != null ? Optional.of(clickable) : null;
        });
        if (button.isEmpty()) {
            return false;
        }
        browser.findDisplayed(PRIVACY_DIALOG_CONFIRM_BUTTON).ifPresent(browser::click);
        return true;
    }

    /** Parses the export and checks it holds the requested month. */
    static List<InverterEntry> parseExport(Path file, YearMonth month) throws Exception {
        List<InverterEntry> entries = parseExcel(file);
        if (entries.isEmpty()) {
            throw new IllegalStateException("export SolaX neobsahuje žádné řádky");
        }
        long inMonth = entries.stream().filter(e -> YearMonth.from(e.dateTime()).equals(month)).count();
        if (inMonth == 0) {
            throw new IllegalStateException("export SolaX neobsahuje data za " + month + " – stáhl se asi starší export");
        }
        log.info("Report | {} SolaX intervals for {}", entries.size(), month);
        return entries;
    }

    /** The first day of the month, when the export has no row of it. */
    static Optional<LocalDate> missingFirstDay(List<InverterEntry> entries, YearMonth month) {
        LocalDate first = month.atDay(1);
        return entries.stream().anyMatch(e -> e.dateTime().toLocalDate().equals(first)) ? Optional.empty() : Optional.of(first);
    }

    /**
     * The export holds day-cumulative counters (kWh) per 5 minutes; each row becomes the energy
     * since the previous row of the same day, in MWh.
     */
    static List<InverterEntry> parseExcel(Path path) throws Exception {
        List<InverterEntry> entries = new ArrayList<>();
        DateTimeFormatter timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        try (Workbook workbook = WorkbookFactory.create(path.toFile())) {
            Sheet sheet = workbook.getSheetAt(0);
            InverterEntry previous = null;
            LocalDateTime previousTime = null;
            int index = 0;
            for (Row row : sheet) {
                if (++index < 3) continue; // header and sub-header

                LocalDateTime time = LocalDateTime.parse(row.getCell(1).getStringCellValue(), timeFormatter);
                if (time.toLocalTime().equals(LocalTime.MIDNIGHT)) {
                    continue;
                }
                if (previousTime != null && previousTime.getDayOfMonth() != time.getDayOfMonth()) {
                    previous = null;
                }
                previousTime = time;

                InverterEntry current = new InverterEntry(time,
                        numeric(row.getCell(2)) / 1000, numeric(row.getCell(4)) / 1000,
                        numeric(row.getCell(5)) / 1000, numeric(row.getCell(6)) / 1000);
                entries.add(previous == null ? current : current.minus(previous));
                previous = current;
            }
        }
        return entries;
    }

    private static double numeric(Cell cell) {
        if (cell == null) return 0;
        if (cell.getCellType() == CellType.NUMERIC) return cell.getNumericCellValue();
        String text = new DataFormatter().formatCellValue(cell);
        if (text == null || text.isBlank()) return 0;
        try {
            return Double.parseDouble(text.replace(',', '.'));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
