package me.firestone82.solaxmanager.inverter.model;

/**
 * Persistent work mode of the inverter.
 * <p>
 * The ordinal is the value of the Modbus {@code SolarChargerUseMode} register, so the
 * declaration order must not change.
 */
public enum WorkMode {

    /** Battery covers the house first, surplus goes to the grid. */
    SELF_USE,

    /** Surplus goes to the grid first, the battery gets what is left. */
    FEED_IN_PRIORITY,

    /** Battery is held charged as an outage reserve. */
    BACKUP,

    /** Charging/discharging driven explicitly by {@link ManualMode}. */
    MANUAL;

    /** Czech name, as the dashboard and the activity history show it. */
    public String label() {
        return switch (this) {
            case SELF_USE -> "Vlastní spotřeba";
            case FEED_IN_PRIORITY -> "Priorita dodávky";
            case BACKUP -> "Záloha";
            case MANUAL -> "Ruční režim";
        };
    }

    public static WorkMode fromRegister(int value) {
        WorkMode[] values = values();
        if (value < 0 || value >= values.length) {
            throw new IllegalArgumentException("Unknown work mode register value " + value);
        }
        return values[value];
    }
}
