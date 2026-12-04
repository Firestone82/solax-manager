package me.firestone82.solaxmanager.gpio;

/**
 * Which supply the house is connected to, as reported by the GPIO switch.
 */
public enum SupplyState {

    /** Metered (CEZ) grid - export is paid the spot price. */
    HIGH,

    /** The second supply - export is paid a fixed price. */
    LOW;

    public boolean isMetered() {
        return this == HIGH;
    }

    public String label() {
        return this == HIGH ? "měřená síť (ČEZ)" : "druhá přípojka";
    }
}
