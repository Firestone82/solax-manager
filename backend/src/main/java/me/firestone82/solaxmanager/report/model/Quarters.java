package me.firestone82.solaxmanager.report.model;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

public final class Quarters {

    private Quarters() {
    }

    /** Start of the quarter hour the time falls into: 10:44:59 -> 10:30. */
    public static LocalDateTime start(LocalDateTime dateTime) {
        return dateTime.truncatedTo(ChronoUnit.HOURS).plusMinutes(dateTime.getMinute() / 15 * 15L);
    }
}
