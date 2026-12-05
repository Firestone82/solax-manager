package me.firestone82.solaxmanager.inverter.control;

import java.time.Duration;
import java.time.Instant;

/**
 * Whether the battery really follows a charging or selling session started over the cloud.
 * <p>
 * The cloud answers "command issued" as soon as it has queued a command, and the inverter's
 * remote control register shows the session even when the battery does nothing - an inverter
 * idling at night with the battery at its minimum takes the command and still does not charge.
 * The battery power read over Modbus is what counts.
 */
final class DeliveryCheck {

    enum Verdict {
        /** Too early to tell, or nothing to read. */
        WAIT,
        /** The battery moves the way the session wants. */
        DELIVERED,
        /** Nothing to check: a full battery cannot charge, one at the reserve cannot sell. */
        NOT_APPLICABLE,
        /** Still nothing after the timeout: send the command again. */
        RESEND,
        /** Still nothing after the command was sent again. */
        GIVE_UP
    }

    static final int MAX_ATTEMPTS = 2;

    private DeliveryCheck() {
    }

    /** Battery power, W, that counts as following a session of this power. */
    static int threshold(int sessionPower) {
        return Math.max(100, Math.min(300, sessionPower / 4));
    }

    /**
     * @param batteryWatts Modbus battery power, positive while charging; {@code null} when unread
     * @param soc          battery SOC, {@code null} when unread
     * @param attempts     how many times the command has been sent
     * @param lastSent     when it was sent the last time
     */
    static Verdict judge(RemoteSession session, Integer batteryWatts, Integer soc, int reserveSoc,
                         int attempts, Instant lastSent, Instant now, Duration timeout) {
        boolean charging = !session.isDischarge();
        int threshold = threshold(session.power());

        if (batteryWatts != null && (charging ? batteryWatts >= threshold : batteryWatts <= -threshold)) {
            return Verdict.DELIVERED;
        }

        if (soc != null && (charging ? soc >= 98 : soc <= reserveSoc + 1)) {
            return Verdict.NOT_APPLICABLE;
        }

        if (batteryWatts == null || now.isBefore(lastSent.plus(timeout))) {
            return Verdict.WAIT;
        }

        return attempts < MAX_ATTEMPTS ? Verdict.RESEND : Verdict.GIVE_UP;
    }
}
