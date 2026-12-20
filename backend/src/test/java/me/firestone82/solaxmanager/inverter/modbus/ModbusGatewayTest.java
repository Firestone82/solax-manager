package me.firestone82.solaxmanager.inverter.modbus;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.common.IntegrationMode;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModbusGatewayTest {

    private final SafetyShutdown safety = mock(SafetyShutdown.class);
    private final WriteBudget budget = mock(WriteBudget.class);
    private final ActionLog actions = mock(ActionLog.class);

    @Test
    void aReadIsTriedThreeTimesOnFreshConnections() {
        FlakyTransport transport = new FlakyTransport(
                new ModbusException("No answer within 3000 ms", true),
                new ModbusException("Malformed response reading 0x6c", true));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety, actions, Clock.systemUTC());

        assertThat(gateway.readInput("phase power", 0x6C, 1)).hasValueSatisfying(r -> assertThat(r).containsExactly(42));
        assertThat(transport.calls).isEqualTo(3);
        assertThat(transport.opened).isEqualTo(3);
        assertThat(gateway.consecutiveFailures()).isZero();
        verify(actions, never()).failed(anyString(), any(), anyString(), anyString());
    }

    @Test
    void aReadFailingEveryTimeCountsOnce() {
        FlakyTransport transport = new FlakyTransport(
                new ModbusException("No answer", true), new ModbusException("No answer", true), new ModbusException("No answer", true));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety, actions, Clock.systemUTC());

        assertThat(gateway.readInput("feed-in power", 0x46, 2)).isEmpty();
        assertThat(transport.calls).isEqualTo(3);
        assertThat(gateway.consecutiveFailures()).isEqualTo(1);
        verify(safety, never()).shutdown(anyString());
        verify(actions).failed("modbus", ActionType.ERROR, "Modbus neodpovídá správně", "read feed-in power: No answer");
    }

    @Test
    void anInverterRefusalIsNotRetried() {
        FlakyTransport transport = new FlakyTransport(new ModbusException("Modbus exception 2", false));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety, actions, Clock.systemUTC());

        assertThat(gateway.readHolding("work mode", 0x8B, 1)).isEmpty();
        assertThat(transport.calls).isEqualTo(1);
        verify(actions).failed(eq("modbus"), eq(ActionType.ERROR), anyString(), anyString());
    }

    @Test
    void aWriteIsRepeatedOnceOnly() {
        when(budget.tryAcquire(anyString(), anyInt())).thenReturn(WriteBudget.Decision.GRANTED);
        FlakyTransport transport = new FlakyTransport(
                new ModbusException("No answer", true), new ModbusException("No answer", true), new ModbusException("No answer", true));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety, actions, Clock.systemUTC());

        assertThat(gateway.write("work mode", 0x1F, 1)).isFalse();
        assertThat(transport.calls).isEqualTo(2);
    }

    @Test
    void groupsReadFailuresAcrossSuccessfulPollsUntilTheIntervalExpires() {
        ModbusException noAnswer = new ModbusException("No answer", true);
        FlakyTransport transport = new FlakyTransport(noAnswer, noAnswer, noAnswer, noAnswer, noAnswer, noAnswer);
        Clock clock = mock(Clock.class);
        Instant start = Instant.EPOCH;
        when(clock.instant()).thenReturn(start, start.plusSeconds(5), start.plusSeconds(20), start.plusSeconds(900));
        ModbusGateway gateway = new ModbusGateway(transport, properties(), budget, safety, actions, clock);

        assertThat(gateway.readInput("battery SOC", 0x1C, 1)).isEmpty();
        assertThat(gateway.readInput("battery SOC", 0x1C, 1)).isEmpty();
        verify(actions).failed(eq("modbus"), eq(ActionType.ERROR), anyString(), anyString());

        assertThat(gateway.readInput("battery SOC", 0x1C, 1)).isPresent();
        transport.failures.addAll(java.util.List.of(noAnswer, noAnswer, noAnswer));
        assertThat(gateway.readInput("battery SOC", 0x1C, 1)).isEmpty();
        verify(actions).failed(eq("modbus"), eq(ActionType.ERROR), anyString(), anyString());
        transport.failures.addAll(java.util.List.of(noAnswer, noAnswer, noAnswer));
        assertThat(gateway.readInput("battery SOC", 0x1C, 1)).isEmpty();
        verify(actions, times(2)).failed(eq("modbus"), eq(ActionType.ERROR), anyString(), anyString());
        verify(actions).failed(eq("modbus"), eq(ActionType.ERROR), anyString(), contains("hlášení: 2"));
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
