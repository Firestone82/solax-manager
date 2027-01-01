package me.firestone82.solaxmanager.stats;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Something odd the statistics found in a day's samples.
 *
 * @param start  when it began
 * @param end    when it ended (or the last sample, for one still going on today)
 * @param title  what happened, in Czech
 * @param detail the numbers behind it
 */
public record Anomaly(LocalDate day, Kind kind, Severity severity, Instant start, Instant end, String title,
                      String detail) {

    public enum Kind {
        /** The SOC moved much further than the battery's energy explains, within minutes. */
        SOC_JUMP,
        /** A charge or discharge moved the SOC much more or much less than its energy should. */
        CAPACITY,
        /** The battery stood idle in self-use while the surplus went to the grid. */
        CHARGE_IDLE,
        /** The battery stood idle in self-use while the house drew from the grid. */
        DISCHARGE_IDLE,
        /** The battery's temperature was out of range. */
        TEMPERATURE
    }

    public enum Severity {INFO, WARNING}
}
