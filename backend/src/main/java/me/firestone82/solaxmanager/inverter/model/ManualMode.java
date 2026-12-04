package me.firestone82.solaxmanager.inverter.model;

/**
 * Sub-mode while the work mode is {@link WorkMode#MANUAL}. The ordinal is the Modbus
 * {@code ManualMode} register value.
 */
public enum ManualMode {
    STOP_CHARGE_DISCHARGE,
    FORCE_CHARGE,
    FORCE_DISCHARGE
}
