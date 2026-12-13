package me.firestone82.solaxmanager.activity;

import java.time.Instant;

/**
 * One line of the activity history.
 *
 * @param title   what happened, in one line
 * @param detail  why - the numbers the decision was made on
 * @param success false when the action failed
 * @param changed false for a check that found nothing to do
 * @param source  the device a dashboard action came from, {@code null} for the automation
 */
public record ActionEntry(
        long id,
        Instant ts,
        String module,
        ActionType type,
        String title,
        String detail,
        boolean success,
        boolean changed,
        ClientSource source
) {
}
