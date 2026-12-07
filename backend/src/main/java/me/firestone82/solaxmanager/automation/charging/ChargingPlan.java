package me.firestone82.solaxmanager.automation.charging;

import java.time.Instant;
import java.time.LocalDate;

/**
 * A window in which the battery is charged from the grid.
 *
 * @param power        AC power drawn for the battery, W
 * @param targetSoc    the window ends early once the battery reaches this, %; {@code null} = runs to its end
 * @param averagePrice spot price over the window, CZK/kWh
 * @param expectedKwh  energy bought, kWh
 * @param expectedCost what that energy costs at the spot price, CZK
 * @param origin       who planned it: {@code manual} from the dashboard, {@code selling} for a morning sale
 */
public record ChargingPlan(
        long id,
        LocalDate day,
        Instant start,
        Instant end,
        int power,
        Integer targetSoc,
        Double averagePrice,
        Double expectedKwh,
        Double expectedCost,
        State state,
        String reason,
        String origin,
        Instant createdAt,
        Instant updatedAt
) {

    public enum State {
        /** Waiting for its start. */
        ARMED,
        /** Charging now. */
        RUNNING,
        DONE,
        CANCELLED,
        /** Not started - the window had passed, the battery was already full, ... */
        SKIPPED,
        FAILED
    }

    public boolean isOpen() {
        return state == State.ARMED || state == State.RUNNING;
    }
}
