package me.firestone82.solaxmanager.stats;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("stats")
public record StatsProperties(
        Duration sampleInterval,
        Duration sampleRetention,
        Duration actionRetention,
        Duration weatherRetention,
        Duration priceRetention
) {
}
