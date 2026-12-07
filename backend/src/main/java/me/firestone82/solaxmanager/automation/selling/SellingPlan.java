package me.firestone82.solaxmanager.automation.selling;

import java.time.Instant;
import java.time.LocalDate;

/**
 * A selling window, or the record that none was planned and why.
 *
 * @param stopSoc the discharge stops at this charge, %; {@code null} = at the reserve
 * @param kind    which automatic window the plan belongs to; manual plans are {@link Kind#EVENING}
 */
public record SellingPlan(
        long id,
        LocalDate day,
        Instant start,
        Instant end,
        Instant peakAt,
        Double peakPrice,
        Double averagePrice,
        int dischargePower,
        Integer stopSoc,
        Double expectedKwh,
        Double expectedRevenue,
        boolean manual,
        Kind kind,
        State state,
        String reason,
        Instant createdAt,
        Instant updatedAt
) {

    public enum Kind {
        /** The evening peak, sold from what the sun charged during the day. */
        EVENING,
        /** The morning peak, sold from what was bought from the grid at night. */
        MORNING
    }

    public enum State {
        /** Waiting for its start. */
        ARMED,
        /** Discharging now. */
        RUNNING,
        DONE,
        CANCELLED,
        /** Not started - the battery was below the threshold, the module off, ... */
        SKIPPED,
        FAILED,
        /** The planner decided not to sell today. */
        REJECTED
    }

    public boolean isOpen() {
        return state == State.ARMED || state == State.RUNNING;
    }
}
