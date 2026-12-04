package me.firestone82.solaxmanager.activity;

public enum ActionType {
    /** A scheduled check that looked and decided. */
    CHECK,
    MODE_CHANGE,
    EXPORT_LIMIT,
    SELL_PLAN,
    SELL_START,
    SELL_END,
    CHARGE,
    CHARGE_PLAN,
    REMOTE_CONTROL,
    SUPPLY_CHANGE,
    MODULE_TOGGLE,
    SAFETY,
    /** The monthly report was made (or failed). */
    REPORT,
    ERROR
}
