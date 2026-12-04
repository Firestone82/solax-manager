package me.firestone82.solaxmanager.report.browser;

import org.openqa.selenium.By;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeDriverService;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Chrome driven by Selenium, with the waiting, clicking and download helpers the portal
 * scrapers share. Taken over from SolaxStatistics.
 */
public class BrowserSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BrowserSession.class);

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private final WebDriver driver;
    private final Path downloadDir;
    private final WebDriverWait wait;

    private BrowserSession(WebDriver driver, Path downloadDir) {
        this.driver = driver;
        this.downloadDir = downloadDir;
        this.wait = createWait(driver, DEFAULT_TIMEOUT);
    }

    /**
     * Starts a Chrome which downloads into the directory.
     *
     * @param binary Chrome executable, blank for the default
     * @param driver chromedriver executable, blank for Selenium Manager
     */
    public static BrowserSession open(Path downloadDir, boolean headless, String binary, String driver) {
        ChromeOptions options = new ChromeOptions();
        options.addArguments("--no-sandbox", "--disable-dev-shm-usage");
        if (headless) {
            options.addArguments("--headless=new", "--disable-gpu");
        }
        // a fixed desktop size, so the layout (and the selectors) are the same with and without a window
        options.addArguments("--window-size=1920,1080");
        // the texts the scrapers look for (e.g. export statuses) are the English ones
        options.addArguments("--lang=en-US");
        if (binary != null && !binary.isBlank()) {
            options.setBinary(binary);
        }
        options.setExperimentalOption("prefs", Map.of(
                "download.default_directory", downloadDir.toFile().getAbsolutePath(),
                "download.prompt_for_download", false,
                "download.directory_upgrade", true,
                "safebrowsing.enabled", true,
                "intl.accept_languages", "en-US,en"));

        ChromeDriver chrome = driver != null && !driver.isBlank()
                ? new ChromeDriver(new ChromeDriverService.Builder().usingDriverExecutable(new File(driver)).build(), options)
                : new ChromeDriver(options);
        return new BrowserSession(chrome, downloadDir);
    }

    public WebDriver driver() {
        return driver;
    }

    public Path downloadDir() {
        return downloadDir;
    }

    // ---------------------------------------------------------------- navigation

    public void navigate(String url) {
        log.trace("Browser | navigating to {}", withoutQuery(url));
        driver.get(url);
    }

    public void reload() {
        driver.navigate().refresh();
    }

    /** The current URL, or a placeholder when the browser no longer answers. */
    public String currentUrl() {
        try {
            String url = driver.getCurrentUrl();
            return url != null ? url : "unknown page";
        } catch (Exception e) {
            return "unknown page";
        }
    }

    /** A URL without its query, for the log - login redirects carry tokens in it. */
    public static String withoutQuery(String url) {
        int query = url.indexOf('?');
        return query >= 0 ? url.substring(0, query) : url;
    }

    // ---------------------------------------------------------------- waiting

    public <T> T waitUntil(Function<? super WebDriver, T> condition) {
        return wait.until(condition);
    }

    public <T> T waitUntil(Function<? super WebDriver, T> condition, Duration timeout) {
        return createWait(driver, timeout).until(condition);
    }

    public WebElement waitForPresent(By locator) {
        return wait.until(ExpectedConditions.presenceOfElementLocated(locator));
    }

    public WebElement waitForVisible(By locator) {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(locator));
    }

    public WebElement waitForClickable(By locator) {
        return wait.until(ExpectedConditions.elementToBeClickable(locator));
    }

    public WebElement waitForClickable(WebElement element) {
        return wait.until(ExpectedConditions.elementToBeClickable(element));
    }

    /**
     * Waits until the URL has not changed for a while, e.g. while a single page application
     * keeps redirecting.
     *
     * @return false when it did not settle in time
     */
    public boolean waitForStableUrl(Duration stableFor, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        String lastUrl = currentUrl();
        long stableSince = System.nanoTime();

        while (System.nanoTime() < deadline) {
            Thread.sleep(500);
            String url = currentUrl();
            if (!Objects.equals(url, lastUrl)) {
                lastUrl = url;
                stableSince = System.nanoTime();
            } else if (System.nanoTime() - stableSince >= stableFor.toNanos()) {
                return true;
            }
        }
        return false;
    }

    public void pause(long millis, String reason) throws InterruptedException {
        log.trace("Browser | sleeping {} ms ({})", millis, reason);
        Thread.sleep(millis);
    }

    // ---------------------------------------------------------------- interaction

    /** The first displayed element matching the locator, without waiting. */
    public Optional<WebElement> findDisplayed(By locator) {
        for (WebElement element : driver.findElements(locator)) {
            try {
                if (element.isDisplayed()) {
                    return Optional.of(element);
                }
            } catch (StaleElementReferenceException ignored) {
                // re-rendered meanwhile, the next one
            }
        }
        return Optional.empty();
    }

    public void click(By locator) {
        click(waitForClickable(locator));
    }

    /** Clicks, falling back to a JavaScript click when something (a popup) covers the element. */
    public void click(WebElement element) {
        try {
            element.click();
        } catch (ElementNotInteractableException e) {
            jsClick(element);
        }
    }

    public void jsClick(WebElement element) {
        executeScript("arguments[0].click();", element);
    }

    /** Types into the input once it is clickable. The text is not logged - it can be a password. */
    public void type(By locator, String text) {
        waitForClickable(locator).sendKeys(text);
    }

    public Object executeScript(String script, Object... args) {
        return ((JavascriptExecutor) driver).executeScript(script, args);
    }

    // ---------------------------------------------------------------- downloads

    public Set<Path> listDownloads() {
        try (Stream<Path> stream = Files.list(downloadDir)) {
            return stream.collect(Collectors.toSet());
        } catch (IOException e) {
            return Set.of();
        }
    }

    /** Waits for a file, not among {@code existing}, to be completely downloaded. */
    public Optional<Path> waitForNewDownload(Set<Path> existing, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        Map<Path, Long> sizes = new HashMap<>();

        while (System.nanoTime() < deadline) {
            for (Path file : listDownloads()) {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (existing.contains(file) || name.endsWith(".crdownload") || name.endsWith(".tmp") || name.startsWith(".")) {
                    continue;
                }
                long size = file.toFile().length();
                // done once the size stops changing
                if (size > 0 && Objects.equals(sizes.put(file, size), size)) {
                    return Optional.of(file);
                }
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------------- diagnostics

    /** Saves a screenshot of the current page into the directory. */
    public Optional<Path> saveScreenshot(Path dir, String prefix) {
        try {
            Files.createDirectories(dir);
            File shot = ((TakesScreenshot) driver).getScreenshotAs(OutputType.FILE);
            Path target = dir.resolve("%s-%d.png".formatted(prefix, System.currentTimeMillis()));
            Files.copy(shot.toPath(), target, StandardCopyOption.REPLACE_EXISTING);
            log.warn("Browser | screenshot of the failed page: {}", target.toAbsolutePath());
            return Optional.of(target);
        } catch (Exception e) {
            log.debug("Browser | no screenshot of the page: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void close() {
        try {
            driver.quit();
        } catch (Exception e) {
            log.trace("Browser | ignoring an error on quit: {}", e.getMessage());
        }
    }

    private static WebDriverWait createWait(WebDriver driver, Duration timeout) {
        WebDriverWait wait = new WebDriverWait(driver, timeout);
        wait.ignoring(StaleElementReferenceException.class);
        return wait;
    }
}
