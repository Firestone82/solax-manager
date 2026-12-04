package me.firestone82.solaxmanager.inverter.cloud;

import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.time.Duration;
import java.util.Optional;

/**
 * SolaX Cloud operations. Every command returns whether the cloud accepted it for delivery;
 * the cloud queues commands, so acceptance does not mean the inverter has executed it yet -
 * callers verify over Modbus.
 */
public interface SolaxCloud {

    boolean isEnabled();

    Optional<CloudReading> read();

    boolean setWorkMode(WorkMode mode);

    /** Persistent export limit, W. Officially supported only on NEO and EMS1000+AELIO. */
    boolean setExportLimit(int watts);

    /**
     * Remote control session at a fixed battery power for a fixed time, after which the
     * inverter returns to its work mode on its own.
     *
     * @param batteryWatts positive discharges the battery, negative charges it
     */
    boolean pushPower(int batteryWatts, Duration duration);

    /**
     * Remote control session that charges (or discharges) until the battery reaches a state
     * of charge; the inverter ends it by itself.
     *
     * @param acWatts positive charges the battery, negative discharges it
     */
    boolean socTarget(int targetSoc, int acWatts);

    /** Ends a running remote control session. */
    boolean exitRemoteControl();

    /**
     * Remote control modes without a power target, used to make the inverter behave like
     * another work mode for a while. Each runs for its duration and then hands the inverter
     * back to its persistent work mode on its own; none of them writes a setting.
     */
    enum VppMode {
        /** Mode 6 - self-consumption: battery charges from surplus and covers the house. */
        SELF_CONSUME,
        /** Mode 7 - battery charges from PV only and never discharges. */
        SELF_CONSUME_CHARGE_ONLY,
        /** Mode 5 - battery idle; PV covers the house, the rest goes to the grid. */
        PUSH_POWER_ZERO
    }

    boolean vppMode(VppMode mode, Duration duration);
}
