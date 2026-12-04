package me.firestone82.solaxmanager.inverter.model;

/**
 * The two ways to talk to the inverter.
 */
public enum Transport {

    /** SolaX Cloud OpenAPI: free and remote, commands are queued, readings minutes old. */
    CLOUD,

    /** Local Modbus TCP: instant and authoritative, every persistent write is a flash cycle. */
    MODBUS
}
