package me.firestone82.solaxmanager.inverter.modbus;

public class ModbusException extends RuntimeException {

    /** True when the connection itself failed and a fresh one may succeed. */
    private final boolean connectionProblem;

    public ModbusException(String message, boolean connectionProblem) {
        super(message);
        this.connectionProblem = connectionProblem;
    }

    public ModbusException(String message, Throwable cause) {
        super(message, cause);
        this.connectionProblem = true;
    }

    public boolean isConnectionProblem() {
        return connectionProblem;
    }
}
