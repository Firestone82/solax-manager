package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.time.Instant;

/**
 * A selling or charging session.
 *
 * @param transport   the transport that started it
 * @param endsAt      planned end, {@code null} for "until the target SOC"
 * @param targetSoc   target SOC for {@link Kind#CHARGE_TO_SOC}
 * @param power       battery power, W (always positive)
 * @param restoreMode work mode to return to after a managed session
 * @param mode        for {@link Kind#MODE_WINDOW}: the mode the inverter behaves like
 * @param managed     this application has to end the session (restore the work mode);
 *                    false for cloud remote control, which the inverter ends by itself
 */
public record RemoteSession(
        long id,
        Kind kind,
        Transport transport,
        String origin,
        Instant startedAt,
        Instant endsAt,
        Integer targetSoc,
        int power,
        WorkMode restoreMode,
        State state,
        Instant endedAt,
        String endReason,
        WorkMode mode,
        boolean managed
) {

    public enum Kind {
        DISCHARGE,
        CHARGE,
        CHARGE_TO_SOC,
        /** Behave like another work mode for a while. */
        MODE_WINDOW;

        /** Selling and charging outrank mode windows. */
        public boolean isEnergy() {
            return this != MODE_WINDOW;
        }
    }

    public enum State {ACTIVE, ENDED}

    public boolean isActive() {
        return state == State.ACTIVE;
    }

    public boolean isDischarge() {
        return kind == Kind.DISCHARGE;
    }

    public boolean isModeWindow() {
        return kind == Kind.MODE_WINDOW;
    }
}
