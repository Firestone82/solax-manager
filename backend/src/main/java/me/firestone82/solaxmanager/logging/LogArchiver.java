package me.firestone82.solaxmanager.logging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Logs are written one file per day ({@code logs/app.yyyy-MM-dd.log}, see logback-spring.xml).
 * Once a month is over, its daily files are moved into {@code logs/archive/yyyy-MM.zip}.
 */
@Component
public class LogArchiver {

    private static final Logger log = LoggerFactory.getLogger(LogArchiver.class);
    private static final Pattern DAILY = Pattern.compile("app\\.(\\d{4})-(\\d{2})-(\\d{2})\\.log");

    private final Path directory;
    private final Path archiveDirectory;
    private final Clock clock;

    public LogArchiver(@Value("${logs.directory}") String directory,
                       @Value("${logs.archive-directory}") String archiveDirectory,
                       Clock clock) {
        this.directory = Path.of(directory);
        this.archiveDirectory = Path.of(archiveDirectory);
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        archive();
    }

    @Scheduled(cron = "${logs.archive-cron}", zone = "${app.zone}")
    public void scheduled() {
        archive();
    }

    /** @return number of daily files archived */
    public synchronized int archive() {
        if (!Files.isDirectory(directory)) {
            return 0;
        }

        YearMonth current = YearMonth.now(clock);
        Map<YearMonth, List<Path>> byMonth = new TreeMap<>();

        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "app.*.log")) {
            for (Path file : files) {
                Matcher m = DAILY.matcher(file.getFileName().toString());
                if (m.matches()) {
                    YearMonth month = YearMonth.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                    if (month.isBefore(current)) {
                        byMonth.computeIfAbsent(month, k -> new ArrayList<>()).add(file);
                    }
                }
            }
        } catch (IOException e) {
            log.warn("Logs | cannot list {}: {}", directory, e.getMessage());
            return 0;
        }

        int archived = 0;
        for (Map.Entry<YearMonth, List<Path>> entry : byMonth.entrySet()) {
            archived += archiveMonth(entry.getKey(), entry.getValue());
        }

        if (archived > 0) {
            log.info("Logs | archived {} daily file(s) into {}", archived, archiveDirectory);
        }
        return archived;
    }

    private int archiveMonth(YearMonth month, List<Path> files) {
        try {
            Files.createDirectories(archiveDirectory);
            Path zip = archiveDirectory.resolve(month + ".zip").toAbsolutePath();
            URI uri = URI.create("jar:" + zip.toUri());

            int count = 0;
            try (FileSystem fs = FileSystems.newFileSystem(uri, Map.of("create", "true"))) {
                for (Path file : files) {
                    Files.copy(file, fs.getPath(file.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
                    count++;
                }
            }

            // Only once the archive is closed (written) are the originals removed.
            for (Path file : files) {
                Files.deleteIfExists(file);
            }

            return count;
        } catch (IOException e) {
            log.warn("Logs | archiving {} failed: {}", month, e.getMessage());
            return 0;
        }
    }
}
