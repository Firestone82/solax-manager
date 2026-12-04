package me.firestone82.solaxmanager.logging;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LogArchiverTest {

    @TempDir
    Path dir;

    @Test
    void dailyFilesOfPastMonthsGoIntoMonthlyZips() throws IOException {
        Path logs = dir.resolve("logs");
        Files.createDirectories(logs);
        for (String name : new String[]{"app.2026-10-30.log", "app.2026-10-31.log", "app.2026-11-01.log",
                "app.2026-12-01.log", "app.log"}) {
            Files.writeString(logs.resolve(name), name);
        }

        Clock clock = Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneId.of("Europe/Prague"));
        LogArchiver archiver = new LogArchiver(logs.toString(), logs.resolve("archive").toString(), clock);

        assertThat(archiver.archive()).isEqualTo(3);

        assertThat(logs.resolve("app.2026-10-30.log")).doesNotExist();
        assertThat(logs.resolve("app.2026-11-01.log")).doesNotExist();
        assertThat(logs.resolve("app.2026-12-01.log")).exists();
        assertThat(logs.resolve("app.log")).exists();

        Path october = logs.resolve("archive/2026-10.zip");
        assertThat(october).exists();
        try (FileSystem zip = FileSystems.newFileSystem(URI.create("jar:" + october.toUri()), Map.of())) {
            assertThat(Files.readString(zip.getPath("app.2026-10-31.log"))).isEqualTo("app.2026-10-31.log");
        }

        // a later run adds to an existing archive
        Files.writeString(logs.resolve("app.2026-10-29.log"), "late");
        assertThat(archiver.archive()).isEqualTo(1);
        try (FileSystem zip = FileSystems.newFileSystem(URI.create("jar:" + october.toUri()), Map.of())) {
            assertThat(Files.exists(zip.getPath("app.2026-10-29.log"))).isTrue();
            assertThat(Files.exists(zip.getPath("app.2026-10-30.log"))).isTrue();
        }
    }
}
