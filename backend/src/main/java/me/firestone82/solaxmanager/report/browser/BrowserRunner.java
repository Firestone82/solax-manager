package me.firestone82.solaxmanager.report.browser;

import me.firestone82.solaxmanager.report.ReportException;
import me.firestone82.solaxmanager.report.ReportProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Opens a fresh Chrome for a scraper, runs its steps and closes it again. When a step fails,
 * the page it stopped on is saved as a screenshot into {@code <report dir>/errors} and the
 * failure becomes a {@link ReportException} of the step, carrying that screenshot.
 */
@Component
public class BrowserRunner {

    private static final Logger log = LoggerFactory.getLogger(BrowserRunner.class);

    private final ReportProperties properties;

    public BrowserRunner(ReportProperties properties) {
        this.properties = properties;
    }

    public <T> T run(String name, boolean headless, ReportException.Step step, BrowserTask<T> task) {
        Path downloads;
        try {
            downloads = Files.createTempDirectory(name.toLowerCase(Locale.ROOT) + "-downloads");
        } catch (IOException e) {
            throw new ReportException(step, "Nelze vytvořit složku pro stažené soubory: " + e.getMessage(), e);
        }

        BrowserSession browser;
        try {
            ReportProperties.Browser config = properties.browser();
            browser = BrowserSession.open(downloads, headless, config.binary(), config.driver());
        } catch (Exception e) {
            deleteQuietly(downloads);
            throw new ReportException(step, name + ": nepodařilo se spustit Chrome – " + e.getMessage(), e);
        }

        long started = System.nanoTime();
        try {
            T result = task.run(browser);
            keepDownloads(name, downloads);
            log.debug("Report | {} finished in {} ms", name, (System.nanoTime() - started) / 1_000_000);
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReportException(step, name + ": přerušeno", e);
        } catch (Exception e) {
            String page = BrowserSession.withoutQuery(browser.currentUrl());
            Path screenshot = browser.saveScreenshot(Path.of(properties.directory(), "errors"), name.toLowerCase(Locale.ROOT) + "-error").orElse(null);
            log.error("Report | {} failed at {}: {}", name, page, e.getMessage(), e);
            throw new ReportException(step, name + " selhal na stránce " + page + ": " + e.getMessage(), e, screenshot);
        } finally {
            browser.close();
            deleteQuietly(downloads);
        }
    }

    /** The files a portal gave last time stay in {@code <report dir>/downloads/<portal>}, to look into when its numbers look odd. */
    private void keepDownloads(String name, Path downloads) {
        Path target = Path.of(properties.directory(), "downloads", name.toLowerCase(Locale.ROOT));
        try (Stream<Path> files = Files.list(downloads)) {
            List<Path> list = files.filter(Files::isRegularFile).toList();
            if (list.isEmpty()) return;
            deleteQuietly(target);
            Files.createDirectories(target);
            for (Path file : list) {
                Files.copy(file, target.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.debug("Report | the {} download is not kept: {}", name, e.getMessage());
        }
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // a temp directory, the system cleans it up anyway
        }
    }

    @FunctionalInterface
    public interface BrowserTask<T> {
        T run(BrowserSession browser) throws Exception;
    }
}
