package me.firestone82.solaxmanager.report.model;

import java.time.LocalDateTime;

/** The day-ahead price of a quarter hour (of an hour before October 2025), per MWh. */
public record SpotPrice(LocalDateTime dateTime, double czkPriceMWh, double eurPriceMWh) {
}
