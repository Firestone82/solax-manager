package me.firestone82.solaxmanager.automation.core;

import java.time.Instant;

/**
 * Something a module will do (or look at) during a day, for the dashboard's plan chart.
 *
 * @param until end of a range (e.g. a selling window), {@code null} for a single moment
 */
public record PlannedAction(String module, Instant at, Instant until, String title, String detail) {

    public static PlannedAction at(String module, Instant at, String title, String detail) {
        return new PlannedAction(module, at, null, title, detail);
    }

    public static PlannedAction range(String module, Instant from, Instant until, String title, String detail) {
        return new PlannedAction(module, from, until, title, detail);
    }
}
