package me.firestone82.solaxmanager.automation.core;

import java.time.Instant;
import java.util.Optional;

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

    /**
     * A planned window as far as it actually ran: one that finished early ends where it stopped,
     * a cancelled one shows only the part that ran (nothing if it was cancelled before its start).
     *
     * @param closedAt when the window was last changed - for a finished or cancelled one, when it stopped
     */
    public static Optional<PlannedAction> window(String module, Instant start, Instant end, Instant closedAt,
                                                 boolean finished, boolean cancelled, String title, String detail) {
        if (cancelled && (closedAt == null || !closedAt.isAfter(start))) {
            return Optional.empty();
        }
        Instant until = (finished || cancelled) && closedAt != null && closedAt.isBefore(end) ? closedAt : end;
        return Optional.of(range(module, start, until, title, detail));
    }
}
