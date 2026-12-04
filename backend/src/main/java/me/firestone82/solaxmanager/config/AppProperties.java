package me.firestone82.solaxmanager.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/**
 * @param zone    time zone of the installation; every schedule and every calendar day uses it
 * @param dataDir directory holding the SQLite database
 * @param dbFile  database file name inside {@code dataDir}
 */
@ConfigurationProperties("app")
public record AppProperties(ZoneId zone, String dataDir, String dbFile) {
}
