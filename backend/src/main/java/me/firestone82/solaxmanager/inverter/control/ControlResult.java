package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.model.Transport;

/**
 * Outcome of a command to the inverter.
 *
 * @param transport the transport that got it done, {@code null} when nothing was sent
 * @param verified  whether the result was confirmed by reading it back
 */
public record ControlResult(Outcome outcome, Transport transport, boolean verified, String message) {

    public enum Outcome {APPLIED, UNCHANGED, FAILED}

    public static ControlResult applied(Transport transport, boolean verified, String message) {
        return new ControlResult(Outcome.APPLIED, transport, verified, message);
    }

    public static ControlResult unchanged(String message) {
        return new ControlResult(Outcome.UNCHANGED, null, true, message);
    }

    public static ControlResult failed(String message) {
        return new ControlResult(Outcome.FAILED, null, false, message);
    }

    public boolean ok() {
        return outcome != Outcome.FAILED;
    }

    public boolean changed() {
        return outcome == Outcome.APPLIED;
    }

    /** Human readable "how", for the activity history. */
    public String via() {
        if (transport == null) {
            return "";
        }
        String how = transport == Transport.CLOUD ? "přes cloud" : "přes Modbus";
        return verified ? how : how + " (neověřeno)";
    }
}
