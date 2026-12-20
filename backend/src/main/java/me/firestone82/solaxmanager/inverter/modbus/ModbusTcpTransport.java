package me.firestone82.solaxmanager.inverter.modbus;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;

/**
 * Minimal blocking Modbus TCP client - exactly the three functions this application uses.
 * <p>
 * Deliberately a plain socket: one request at a time, one connection, no event loop that could
 * cancel a request from another thread. Spacing, idle recycling and retries are done one level
 * up in {@link ModbusGateway}.
 */
public class ModbusTcpTransport implements ModbusTransport {

    private static final int MAX_REGISTERS = 125;

    private final String host;
    private final int port;
    private final int timeoutMillis;

    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private int transactionId = 0;

    public ModbusTcpTransport(String host, int port, Duration timeout) {
        this.host = host;
        this.port = port;
        this.timeoutMillis = (int) timeout.toMillis();
    }

    @Override
    public boolean isOpen() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    @Override
    public void open() {
        close();

        try {
            Socket s = new Socket();
            s.setTcpNoDelay(true);
            s.setSoTimeout(timeoutMillis);
            s.connect(new InetSocketAddress(host, port), timeoutMillis);
            this.socket = s;
            this.in = new DataInputStream(s.getInputStream());
            this.out = new DataOutputStream(s.getOutputStream());
        } catch (IOException e) {
            close();
            throw new ModbusException("Cannot connect to " + host + ":" + port + " - " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }

        socket = null;
        in = null;
        out = null;
    }

    @Override
    public int[] readHolding(int unitId, int address, int count) {
        return readRegisters(unitId, 0x03, address, count);
    }

    @Override
    public int[] readInput(int unitId, int address, int count) {
        return readRegisters(unitId, 0x04, address, count);
    }

    @Override
    public void writeSingle(int unitId, int address, int value) {
        byte[] pdu = {
                0x06,
                (byte) (address >> 8), (byte) address,
                (byte) (value >> 8), (byte) value
        };

        byte[] response = exchange(unitId, pdu);

        if (response.length < 5 || response[0] != 0x06) {
            throw new ModbusException("Unexpected response to write of 0x" + Integer.toHexString(address), false);
        }
    }

    private int[] readRegisters(int unitId, int function, int address, int count) {
        if (count < 1 || count > MAX_REGISTERS) {
            throw new IllegalArgumentException("Register count must be 1.." + MAX_REGISTERS + ", got " + count);
        }

        byte[] pdu = {
                (byte) function,
                (byte) (address >> 8), (byte) address,
                (byte) (count >> 8), (byte) count
        };

        byte[] response = exchange(unitId, pdu);
        int byteCount = response.length > 1 ? response[1] & 0xFF : -1;

        if (response[0] != function || byteCount != count * 2 || response.length < 2 + byteCount) {
            // The SolaX dongle sometimes answers with data meant for another request; the
            // connection is out of step after that, a fresh one is not.
            close();
            throw new ModbusException("Malformed response reading 0x" + Integer.toHexString(address), true);
        }

        int[] registers = new int[count];
        for (int i = 0; i < count; i++) {
            registers[i] = ((response[2 + i * 2] & 0xFF) << 8) | (response[3 + i * 2] & 0xFF);
        }

        return registers;
    }

    private byte[] exchange(int unitId, byte[] pdu) {
        if (!isOpen()) {
            throw new ModbusException("Connection is not open", true);
        }

        int tid = (++transactionId) & 0xFFFF;

        try {
            out.writeShort(tid);
            out.writeShort(0);
            out.writeShort(pdu.length + 1);
            out.writeByte(unitId);
            out.write(pdu);
            out.flush();

            while (true) {
                int responseTid = in.readUnsignedShort();
                int protocol = in.readUnsignedShort();
                int length = in.readUnsignedShort();
                in.readUnsignedByte(); // unit id

                if (protocol != 0 || length < 2 || length > 260) {
                    throw new ModbusException("Corrupt Modbus header (protocol " + protocol + ", length " + length + ")", true);
                }

                byte[] response = new byte[length - 1];
                in.readFully(response);

                // A late answer to an earlier, timed out request - drop it and keep reading.
                if (responseTid != tid) {
                    continue;
                }

                if ((response[0] & 0x80) != 0) {
                    if (response.length != 2 || (response[0] & 0x7F) != pdu[0]) {
                        close();
                        throw new ModbusException("Mismatched Modbus exception response", true);
                    }
                    int code = response[1] & 0xFF;
                    throw new ModbusException("Inverter answered with Modbus exception " + code
                            + " (" + describeException(code) + ")", false);
                }

                return response;
            }
        } catch (SocketTimeoutException e) {
            close();
            throw new ModbusException("No answer within " + timeoutMillis + " ms", e);
        } catch (EOFException e) {
            close();
            throw new ModbusException("Connection closed by the inverter", e);
        } catch (IOException e) {
            close();
            throw new ModbusException("I/O error: " + e.getMessage(), e);
        }
    }

    private static String describeException(int code) {
        return switch (code) {
            case 1 -> "illegal function";
            case 2 -> "illegal data address";
            case 3 -> "illegal data value";
            case 4 -> "device failure";
            case 6 -> "device busy";
            default -> "unknown";
        };
    }
}
