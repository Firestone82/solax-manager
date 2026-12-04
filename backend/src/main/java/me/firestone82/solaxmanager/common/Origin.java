package me.firestone82.solaxmanager.common;

/**
 * Who made a change. Stored with mode changes, sessions and actions, and shown on the
 * dashboard, so the values are stable identifiers rather than display names.
 */
public final class Origin {

    public static final String BATTERY = "battery";
    public static final String EXPORT = "export";
    public static final String WEATHER = "weather";
    public static final String SELLING = "selling";
    /** Planned charging from the grid. */
    public static final String CHARGING = "charging";
    public static final String MANUAL = "manual";
    /** A change the inverter reported that this application did not make. */
    public static final String INVERTER = "inverter";
    public static final String SUPPLY = "supply";
    public static final String SYSTEM = "system";

    private Origin() {
    }
}
