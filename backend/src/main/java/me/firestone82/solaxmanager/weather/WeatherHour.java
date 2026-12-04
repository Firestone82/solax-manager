package me.firestone82.solaxmanager.weather;

import java.time.Instant;

/**
 * Forecast for one hour.
 *
 * @param hour    start of the hour
 * @param quality weather type level + cloud cover / 100 (0 clear, 3-5 overcast, 10+ storm)
 */
public record WeatherHour(Instant hour, double quality, String weather, Double cloudCover, Double temperature, String summary) {
}
