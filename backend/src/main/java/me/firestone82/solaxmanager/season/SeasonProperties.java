package me.firestone82.solaxmanager.season;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Summer period as month-day bounds, both inclusive, written {@code MM-dd}. Every other day
 * is winter. A range that wraps the new year ({@code 10-01} to {@code 03-31}) is allowed.
 */
@ConfigurationProperties("season")
public record SeasonProperties(String summerFrom, String summerTo) {
}
