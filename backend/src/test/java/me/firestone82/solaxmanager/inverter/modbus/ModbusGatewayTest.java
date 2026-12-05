package me.firestone82.solaxmanager.inverter.modbus;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModbusGatewayTest {

    private final SafetyShutdown safety = mock(SafetyShutdown.class);
    private final WriteBudget budget = mock(WriteBudget.class);

    @Test
    void aReadIsTriedThreeTimesOnFreshConnections() {
        FlakyTransport transport = new FlakyTransport(
                new ModbusException("No answer within 3000 ms", true),
                new ModbusException("Malformed response reading 0x6c", true));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety);

        assertThat(gateway.readInput("phase power", 0x6C, 1)).hasValueSatisfying(r -> assertThat(r).containsExactly(42));
        assertThat(transport.calls).isEqualTo(3);
        assertThat(transport.opened).isEqualTo(3);
        assertThat(gateway.consecutiveFailures()).isZero();
    }

    @Test
    void aReadFailingEveryTimeCountsOnce() {
        FlakyTransport transport = new FlakyTransport(
                new ModbusException("No answer", true), new ModbusException("No answer", true), new ModbusException("No answer", true));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety);

        assertThat(gateway.readInput("feed-in power", 0x46, 2)).isEmpty();
        assertThat(transport.calls).isEqualTo(3);
        assertThat(gateway.consecutiveFailures()).isEqualTo(1);
        verify(safety, never()).shutdown(anyString());
    }

    @Test
    void anInverterRefusalIsNotRetried() {
        FlakyTransport transport = new FlakyTransport(new ModbusException("Modbus exception 2", false));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety);

        assertThat(gateway.readHolding("work mode", 0x8B, 1)).isEmpty();
        assertThat(transport.calls).isEqualTo(1);
    }

    @Test
    void aWriteIsRepeatedOnceOnly() {
        when(budget.tryAcquire(anyString(), anyInt())).thenReturn(WriteBudget.Decision.GRANTED);
        FlakyTransport transport = new FlakyTransport(
                new ModbusException("No answer", true), new ModbusException("No answer", true), new ModbusException("No answer", true));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety);

        assertThat(gateway.write("work mode", 0x1F, 1)).isFalse();
        assertThat(transport.calls).isEqualTo(2);
    }

    private static ModbusProperties properties() {
        return new ModbusProperties(IntegrationMode.REAL, "127.0.0.1", 502, 1, 2014, Duration.ofMillis(10),
                Duration.ofSeconds(30), Duration.ofMillis(200), false, 5, 10, Duration.ofHours(12));
    }

    /** Fails with the given errors one after another, then answers 42. */
    private static final class FlakyTransport implements ModbusTransport {
        private final Deque<ModbusException> failures = new ArrayDeque<>();
        private boolean open;
        int calls;
        int opened;

        FlakyTransport(ModbusException... failures) {
            this.failures.addAll(java.util.List.of(failures));
        }

        private int[] answer() {
            calls++;
            ModbusException failure = failures.poll();
            if (failure != null) {
                throw failure;
            }
            return new int[]{42};
        }

        @Override
        public int[] readHolding(int unitId, int address, int count) {
            return answer();
        }

        @Override
        public int[] readInput(int unitId, int address, int count) {
            return answer();
        }

        @Override
        public void writeSingle(int unitId, int address, int value) {
            answer();
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void open() {
            open = true;
            opened++;
        }

        @Override
        public void close() {
            open = false;
        }
    }
}
