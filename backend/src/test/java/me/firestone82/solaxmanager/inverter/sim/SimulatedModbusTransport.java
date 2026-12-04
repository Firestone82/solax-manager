package me.firestone82.solaxmanager.inverter.sim;

import me.firestone82.solaxmanager.inverter.model.ManualMode;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.inverter.modbus.ModbusException;
import me.firestone82.solaxmanager.inverter.modbus.ModbusTransport;

/**
 * Modbus register view of the {@link SimulatedInverter}: the same addresses the real
 * X3-Hybrid-G4 answers on, so everything above the transport runs unchanged.
 */
public class SimulatedModbusTransport implements ModbusTransport {

    private final SimulatedInverter inverter;
    private boolean open;
    private volatile boolean failing;

    public SimulatedModbusTransport(SimulatedInverter inverter) {
        this.inverter = inverter;
    }

    /** Makes every request fail, to exercise the failure handling in tests. */
    public void setFailing(boolean failing) {
        this.failing = failing;
    }

    @Override
    public int[] readHolding(int unitId, int address, int count) {
        check();
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = holding(address + i);
        }
        return out;
    }

    @Override
    public int[] readInput(int unitId, int address, int count) {
        check();
        inverter.tick();
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = input(address + i);
        }
        return out;
    }

    @Override
    public void writeSingle(int unitId, int address, int value) {
        check();
        switch (address) {
            case 0x0000 -> inverter.unlock(value);
            case 0x001F -> inverter.setWorkMode(WorkMode.fromRegister(value));
            case 0x0020 -> inverter.setManualMode(ManualMode.values()[value]);
            case 0x0042 -> inverter.setExportLimit(value * 10);
            default -> throw new ModbusException("Simulator: write to unsupported register 0x" + Integer.toHexString(address), false);
        }
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public void open() {
        if (failing) {
            throw new ModbusException("Simulator: connection refused", true);
        }
        open = true;
    }

    @Override
    public void close() {
        open = false;
    }

    private void check() {
        if (failing) {
            open = false;
            throw new ModbusException("Simulator: no answer", true);
        }
    }

    private int holding(int address) {
        if (address >= 0x0000 && address < 0x0007) {
            String sn = SimulatedInverter.SERIAL;
            int i = (address) * 2;
            char hi = i < sn.length() ? sn.charAt(i) : 0;
            char lo = i + 1 < sn.length() ? sn.charAt(i + 1) : 0;
            return (hi << 8) | lo;
        }

        return switch (address) {
            case 0x008B -> inverter.workMode().ordinal();
            case 0x008C -> inverter.manualMode().ordinal();
            case 0x00B6 -> inverter.exportLimit() / 10;
            default -> 0;
        };
    }

    private int input(int address) {
        return switch (address) {
            case 0x0008 -> 38;
            case 0x000A -> (int) Math.round(inverter.pv() / 2);
            case 0x000B -> (int) Math.round(inverter.pv() / 2);
            case 0x0016 -> ((int) Math.round(inverter.battery())) & 0xFFFF;
            case 0x0018 -> 21;
            case 0x001C -> inverter.soc();
            case 0x0046 -> ((int) Math.round(inverter.grid())) & 0xFFFF;
            case 0x0047 -> (((int) Math.round(inverter.grid())) >> 16) & 0xFFFF;
            case 0x006C, 0x0070, 0x0074 -> ((int) Math.round(inverter.inverterPower() / 3)) & 0xFFFF;
            case 0x0054 -> inverter.isUnlocked() ? 1 : 0;
            case 0x0100 -> inverter.remoteControlRegister();
            default -> 0;
        };
    }
}
