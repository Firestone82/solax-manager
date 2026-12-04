package me.firestone82.solaxmanager.inverter.modbus;

/**
 * Raw register access. Values are unsigned 16 bit words; interpreting them is the caller's job.
 * Implementations are not expected to be thread safe - {@link ModbusGateway} serialises calls.
 */
public interface ModbusTransport {

    /** Function 0x03. */
    int[] readHolding(int unitId, int address, int count);

    /** Function 0x04. */
    int[] readInput(int unitId, int address, int count);

    /** Function 0x06. */
    void writeSingle(int unitId, int address, int value);

    boolean isOpen();

    void open();

    void close();
}
