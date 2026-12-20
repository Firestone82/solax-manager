package me.firestone82.solaxmanager.inverter.modbus;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs the client against a tiny in-process Modbus TCP server.
 */
class ModbusTcpTransportTest {

    private ServerSocket server;
    private Thread serverThread;
    private final Map<Integer, Integer> holding = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> input = new ConcurrentHashMap<>();
    private volatile boolean closeAfterReply;

    @BeforeEach
    void start() throws IOException {
        server = new ServerSocket(0);
        serverThread = new Thread(this::serve, "fake-modbus");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());

                while (true) {
                    int tid = in.readUnsignedShort();
                    in.readUnsignedShort();
                    int length = in.readUnsignedShort();
                    int unit = in.readUnsignedByte();
                    byte[] pdu = new byte[length - 1];
                    in.readFully(pdu);

                    byte[] reply = handle(pdu);
                    out.writeShort(tid);
                    out.writeShort(0);
                    out.writeShort(reply.length + 1);
                    out.writeByte(unit);
                    out.write(reply);
                    out.flush();

                    if (closeAfterReply) {
                        break;
                    }
                }
            } catch (IOException ignored) {
                // client went away or server closed
            }
        }
    }

    private byte[] handle(byte[] pdu) {
        int function = pdu[0] & 0xFF;
        int address = ((pdu[1] & 0xFF) << 8) | (pdu[2] & 0xFF);
        int value = ((pdu[3] & 0xFF) << 8) | (pdu[4] & 0xFF);

        switch (function) {
            case 0x03, 0x04 -> {
                Map<Integer, Integer> registers = function == 0x03 ? holding : input;
                if (address == 0x9998) {
                    return new byte[]{(byte) 0x84, 0x01};
                }
                if (address == 0x9999) {
                    return new byte[]{(byte) (function | 0x80), 0x02};
                }
                byte[] reply = new byte[2 + value * 2];
                reply[0] = (byte) function;
                reply[1] = (byte) (value * 2);
                for (int i = 0; i < value; i++) {
                    int word = registers.getOrDefault(address + i, 0);
                    reply[2 + i * 2] = (byte) (word >> 8);
                    reply[3 + i * 2] = (byte) word;
                }
                return reply;
            }
            case 0x06 -> {
                holding.put(address, value);
                return pdu.clone();
            }
            default -> {
                return new byte[]{(byte) (function | 0x80), 0x01};
            }
        }
    }

    private ModbusTcpTransport client() {
        ModbusTcpTransport transport = new ModbusTcpTransport("127.0.0.1", server.getLocalPort(), Duration.ofSeconds(2));
        transport.open();
        return transport;
    }

    @Test
    void readsHoldingAndInputRegisters() {
        holding.put(0x8B, 1);
        input.put(0x1C, 87);
        input.put(0x1D, 0xFFFF);

        ModbusTcpTransport transport = client();

        assertThat(transport.readHolding(1, 0x8B, 1)).containsExactly(1);
        assertThat(transport.readInput(1, 0x1C, 2)).containsExactly(87, 0xFFFF);
        transport.close();
    }

    @Test
    void writesASingleRegister() {
        ModbusTcpTransport transport = client();
        transport.writeSingle(1, 0x42, 395);
        assertThat(holding).containsEntry(0x42, 395);
        transport.close();
    }

    @Test
    void modbusExceptionIsNotAConnectionProblem() {
        ModbusTcpTransport transport = client();

        assertThatThrownBy(() -> transport.readHolding(1, 0x9999, 1))
                .isInstanceOf(ModbusException.class)
                .hasMessageContaining("illegal data address")
                .matches(e -> !((ModbusException) e).isConnectionProblem());
        transport.close();
    }

    @Test
    void exceptionForAnotherFunctionRequiresAFreshConnection() {
        ModbusTcpTransport transport = client();
        assertThatThrownBy(() -> transport.readHolding(1, 0x9998, 1))
                .isInstanceOf(ModbusException.class)
                .matches(e -> ((ModbusException) e).isConnectionProblem());
        assertThat(transport.isOpen()).isFalse();
    }

    @Test
    void connectionClosedByTheInverterIsAConnectionProblem() {
        closeAfterReply = true;
        ModbusTcpTransport transport = client();

        assertThat(transport.readHolding(1, 0x00, 1)).containsExactly(0);
        assertThatThrownBy(() -> transport.readHolding(1, 0x00, 1))
                .isInstanceOf(ModbusException.class)
                .matches(e -> ((ModbusException) e).isConnectionProblem());
        assertThat(transport.isOpen()).isFalse();
    }

    @Test
    void decodesSignedAndSplitValues() {
        assertThat(SolaxModbus.signed16(0xFFFF)).isEqualTo(-1);
        assertThat(SolaxModbus.int32(0xFF38, 0xFFFF)).isEqualTo(-200);
        assertThat(SolaxModbus.int32(1500, 0)).isEqualTo(1500);
        assertThat(SolaxModbus.decodeAscii(new int[]{('H' << 8) | '3', ('4' << 8), 0})).isEqualTo("H34");
    }
}
