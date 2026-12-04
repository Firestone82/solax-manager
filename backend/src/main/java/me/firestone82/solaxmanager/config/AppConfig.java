package me.firestone82.solaxmanager.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.sqlite.SQLiteConfig;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
public class AppConfig {

    private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

    /**
     * The single source of "now". Everything time dependent takes it, so tests can run a
     * module at 13:05 on a Saturday without waiting for one.
     */
    @Bean
    public Clock clock(AppProperties app) {
        return Clock.system(app.zone());
    }

    /**
     * SQLite in WAL mode: readers (the dashboard) never block the writer (the sampler), and
     * the busy timeout makes concurrent writers wait instead of failing.
     */
    @Bean
    public DataSource dataSource(AppProperties app) {
        Path dir = Path.of(app.dataDir());

        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create data directory " + dir.toAbsolutePath(), e);
        }

        Path file = dir.resolve(app.dbFile());
        log.info("Database: {}", file.toAbsolutePath());

        SQLiteConfig sqlite = new SQLiteConfig();
        sqlite.setJournalMode(SQLiteConfig.JournalMode.WAL);
        sqlite.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        sqlite.setBusyTimeout(10_000);
        sqlite.enforceForeignKeys(true);

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("sqlite");
        hikari.setJdbcUrl("jdbc:sqlite:" + file.toAbsolutePath());
        hikari.setDataSourceProperties(sqlite.toProperties());
        hikari.setMaximumPoolSize(4);
        hikari.setMinimumIdle(1);
        return new HikariDataSource(hikari);
    }

    /**
     * Runs the scheduled checks and the selling windows. Several modules fire at the same
     * minute, and a cloud command may be verified for a minute and a half, so one thread would
     * not do.
     */
    @Bean(name = "taskScheduler", destroyMethod = "shutdown")
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(6);
        scheduler.setThreadNamePrefix("scheduler-");
        scheduler.setErrorHandler(t -> log.error("Scheduled task failed", t));
        scheduler.initialize();
        return scheduler;
    }

    /**
     * Runs inverter commands started from the dashboard. A cloud command is verified by
     * reading the value back for up to a minute and a half, which an HTTP request should not
     * sit through.
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService controlExecutor() {
        return Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "control");
            thread.setDaemon(true);
            return thread;
        });
    }
}
