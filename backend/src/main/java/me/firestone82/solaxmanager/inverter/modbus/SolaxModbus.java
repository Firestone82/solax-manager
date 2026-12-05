package me.firestone82.solaxmanager.inverter.modbus;

import jakarta.annotation.PostConstruct;
import me.firestone82.solaxmanager.common.IntegrationMode;
import me.firestone82.solaxmanager.inverter.model.InverterSnapshot;
import me.firestone82.solaxmanager.inverter.model.ManualMode;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Register map of the X3-Hybrid-G4 (Modbus protocol V3.21) and what the values mean.
 * <p>
 * Reads are free; writes of the setting registers ({@code SolarChargerUseMode},
 * {@code ManualMode}, {@code ExportLimit}) go to the inverter's EEPROM and are counted by the
 * write budget in {@link ModbusGateway}.
 */
@Component
public class SolaxModbus {

    private static final Logger log = LoggerFactory.getLogger(SolaxModbus.class);

    // Input registers (0x04)
    static final int IN_BLOCK_START = 0x0008;   // Temperature .. Battery Capacity
    static final int IN_BLOCK_COUNT = 0x001C - 0x0008 + 1;
    static final int IN_TEMPERATURE = 0x0008;
    static final int IN_POWER_DC1 = 0x000A;
    static final int IN_POWER_DC2 = 0x000B;
    static final int IN_BATTERY_POWER = 0x0016;
    static final int IN_BATTERY_TEMPERATURE = 0x0018;
    static final int IN_BATTERY_SOC = 0x001C;
    static final int IN_FEEDIN_POWER = 0x0046;  // int32, LSB word first; positive = export
    static final int IN_GRID_PHASES = 0x006C;   // GridPower_R, _S at +4, _T at +8 (inverter output)
    static final int IN_LOCK_STATE = 0x0054;    // 0 locked, 1 unlocked
    static final int IN_REMOTE_CONTROL = 0x0100; // ModbusPowerControl: 0 = no remote control

    // Holding registers (0x03)
    static final int HOLD_SERIAL = 0x0000;
    static final int HOLD_WORK_MODE = 0x008B;
    static final int HOLD_MANUAL_MODE = 0x008C;
    static final int HOLD_EXPORT_LIMIT = 0x00B6; // units of 10 W

    // Write single register (0x06)
    static final int W_UNLOCK = 0x0000;
    static final int W_WORK_MODE = 0x001F;
    static final int W_MANUAL_MODE = 0x0020;
    static final int W_EXPORT_LIMIT = 0x0042;   // units of 10 W

    private final ModbusGateway modbus;
    private final ModbusProperties properties;

    private volatile String serialNumber;

    public SolaxModbus(ModbusGateway modbus, ModbusProperties properties) {
        this.modbus = modbus;
        this.properties = properties;
    }

    /**
     * Connects, reads the serial number and unlocks the inverter for writes. With
     * {@code fail-fast} an unreachable inverter fails the start-up, so systemd retries later.
     */
    @PostConstruct
    void init() {
        if (properties.mode() == IntegrationMode.DISABLED) {
            log.info("Modbus is disabled");
            return;
        }

        log.info("Modbus | inverter at {}:{} (unit {}), {} ms between requests, budget {} writes / {}",
                properties.host(), properties.port(), properties.unitId(),
                properties.requestDelay().toMillis(), properties.maxWritesPerWindow(), properties.writeWindow());

        Optional<String> serial = modbus.readHolding("serial number", HOLD_SERIAL, 7).map(SolaxModbus::decodeAscii);

        if (serial.isEmpty()) {
            fail("cannot read the inverter serial number at " + properties.host() + ":" + properties.port());
            return;
        }

        this.serialNumber = serial.get();
        log.info("Modbus | inverter serial number {}", serialNumber);

        Optional<Integer> lock = modbus.readInput("lock state", IN_LOCK_STATE, 1).map(r -> r[0]);
        if (lock.isPresent() && lock.get() == 0) {
            log.info("Modbus | inverter locked, entering the advanced password");
            if (!modbus.writeUncounted("unlock password", W_UNLOCK, properties.password())) {
                fail("the inverter refused the advanced password");
            }
        }
    }

    private void fail(String reason) {
        if (properties.failFast()) {
            throw new IllegalStateException("Modbus start-up failed: " + reason
                    + " (set solax.modbus.fail-fast=false to start without the inverter)");
        }

        log.error("Modbus | start-up failed: {} - continuing, Modbus unavailable until it answers", reason);
    }

    public boolean isEnabled() {
        return properties.mode() != IntegrationMode.DISABLED;
    }

    /** Enabled and answered at least once. */
    public boolean isAvailable() {
        return isEnabled() && serialNumber != null;
    }

    public String serialNumber() {
        return serialNumber;
    }

    // ------------------------------------------------------------------ reads

    /**
     * Reads everything Modbus reports into the builder. Six requests, so about six seconds
     * with the default spacing - callers cache the result.
     *
     * @return true when at least the battery or the work mode was read
     */
    public boolean readInto(InverterSnapshot.Builder builder) {
        if (!isEnabled()) {
            return false;
        }

        if (serialNumber == null) {
            // Start-up failed without fail-fast; try again now.
            modbus.readHolding("serial number", HOLD_SERIAL, 7).map(SolaxModbus::decodeAscii)
                    .ifPresent(sn -> serialNumber = sn);

            if (serialNumber == null) {
                return false;
            }
        }

        boolean any = false;

        Optional<int[]> block = modbus.readInput("realtime block", IN_BLOCK_START, IN_BLOCK_COUNT);
        if (block.isPresent()) {
            int[] r = block.get();
            builder.inverterTemperature((double) signed16(r[IN_TEMPERATURE - IN_BLOCK_START]))
                    .pvPower((double) (r[IN_POWER_DC1 - IN_BLOCK_START] + r[IN_POWER_DC2 - IN_BLOCK_START]))
                    .batteryPower((double) signed16(r[IN_BATTERY_POWER - IN_BLOCK_START]))
                    .batteryTemperature((double) signed16(r[IN_BATTERY_TEMPERATURE - IN_BLOCK_START]))
                    .batterySoc(r[IN_BATTERY_SOC - IN_BLOCK_START]);
            any = true;
        }

        modbus.readInput("feed-in power", IN_FEEDIN_POWER, 2)
                .ifPresent(r -> builder.gridPower((double) int32(r[0], r[1])));

        modbus.readInput("inverter phase power", IN_GRID_PHASES, 9)
                .ifPresent(r -> builder.inverterPower((double) (signed16(r[0]) + signed16(r[4]) + signed16(r[8]))));

        Optional<WorkMode> mode = readWorkMode();
        if (mode.isPresent()) {
            builder.workMode(mode.get());
            any = true;
        }

        readExportLimit().ifPresent(builder::exportLimit);
        readRemoteControlActive().ifPresent(builder::remoteControl);

        builder.inverterSn(serialNumber);

        if (builder.inverterPowerValue() != null && builder.gridPowerValue() != null) {
            builder.loadPower(builder.inverterPowerValue() - builder.gridPowerValue());
        }

        return any;
    }

    public Optional<WorkMode> readWorkMode() {
        return modbus.readHolding("work mode", HOLD_WORK_MODE, 1).flatMap(r -> {
            try {
                return Optional.of(WorkMode.fromRegister(r[0]));
            } catch (IllegalArgumentException e) {
                log.warn("Modbus | {}", e.getMessage());
                return Optional.empty();
            }
        });
    }

    public Optional<ManualMode> readManualMode() {
        return modbus.readHolding("manual mode", HOLD_MANUAL_MODE, 1)
                .filter(r -> r[0] >= 0 && r[0] < ManualMode.values().length)
                .map(r -> ManualMode.values()[r[0]]);
    }

    public Optional<Integer> readBatterySoc() {
        return modbus.readInput("battery SOC", IN_BATTERY_SOC, 1).map(r -> r[0]);
    }

    /** W, positive while the battery charges, negative while it discharges. */
    public Optional<Integer> readBatteryPower() {
        return modbus.readInput("battery power", IN_BATTERY_POWER, 1).map(r -> signed16(r[0]));
    }

    /** W. */
    public Optional<Integer> readExportLimit() {
        return modbus.readHolding("export limit", HOLD_EXPORT_LIMIT, 1).map(r -> r[0] * 10);
    }

    /** True while a remote control (VPP) session steers the inverter. */
    public Optional<Boolean> readRemoteControlActive() {
        return modbus.readInput("remote control state", IN_REMOTE_CONTROL, 1).map(r -> r[0] != 0);
    }

    // ------------------------------------------------------------------ writes

    public boolean writeWorkMode(WorkMode mode) {
        return modbus.write("work mode", W_WORK_MODE, mode.ordinal());
    }

    public boolean writeManualMode(ManualMode mode) {
        return modbus.write("manual mode", W_MANUAL_MODE, mode.ordinal());
    }

    /** @param watts 0 to 30000, written in units of 10 W */
    public boolean writeExportLimit(int watts) {
        if (watts < 0 || watts > 30_000) {
            throw new IllegalArgumentException("Export limit out of range: " + watts + " W");
        }

        return modbus.write("export limit", W_EXPORT_LIMIT, Math.round(watts / 10f));
    }

    // ------------------------------------------------------------------ decoding

    static int signed16(int word) {
        return (short) word;
    }

    /** 32 bit value, least significant word first (protocol: "32bit data use little endian"). */
    static int int32(int low, int high) {
        return (high << 16) | (low & 0xFFFF);
    }

    static String decodeAscii(int[] words) {
        StringBuilder sb = new StringBuilder();
        for (int word : words) {
            char hi = (char) ((word >> 8) & 0xFF);
            char lo = (char) (word & 0xFF);
            if (hi != 0) sb.append(hi);
            if (lo != 0) sb.append(lo);
        }
        return sb.toString().trim();
    }
}
