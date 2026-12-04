package me.firestone82.solaxmanager.common;

/**
 * How an external system is reached.
 */
public enum IntegrationMode {

    /** The real thing: the inverter, the cloud, the public API. */
    REAL,

    /** Not used at all. */
    DISABLED
}
