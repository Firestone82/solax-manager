package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.modbus.SolaxModbus;
import me.firestone82.solaxmanager.inverter.model.InverterSnapshot;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InverterServiceLatestTest {

    private Instant now = Instant.parse("2026-12-05T11:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneId.of("Europe/Prague");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @Test
    void theDashboardGetsTheLastReadingAtOnceWhileANewOneIsRead() throws Exception {
        AtomicInteger soc = new AtomicInteger(50);
        AtomicInteger reads = new AtomicInteger();
        SolaxModbus modbus = mock(SolaxModbus.class);
        when(modbus.isEnabled()).thenReturn(true);
        when(modbus.readInto(any())).thenAnswer(call -> {
            reads.incrementAndGet();
            Thread.sleep(300); // a real reading takes seconds
            call.getArgument(0, InverterSnapshot.Builder.class).batterySoc(soc.get());
            return true;
        });
        SolaxCloud cloud = mock(SolaxCloud.class);
        InverterService inverter = new InverterService(modbus, cloud, properties(), mock(ModeChangeRepository.class), clock);

        // nothing read yet: the first call waits
        assertThat(inverter.latest().batterySoc()).isEqualTo(50);
        assertThat(reads).hasValue(1);

        // still fresh: no new reading
        now = now.plusSeconds(10);
        assertThat(inverter.latest().batterySoc()).isEqualTo(50);
        assertThat(reads).hasValue(1);

        // stale: the old value at once, a new one in the background
        soc.set(55);
        now = now.plusSeconds(60);
        long started = System.nanoTime();
        assertThat(inverter.latest().batterySoc()).isEqualTo(50);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(200));
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(inverter.latest().batterySoc()).isEqualTo(55));
        assertThat(reads).hasValue(2);
    }

    private static ControlProperties properties() {
        return new ControlProperties(List.of(), List.of(), List.of(), Duration.ofSeconds(90), Duration.ofSeconds(10),
                Duration.ofSeconds(30), Duration.ofMinutes(5), Duration.ofSeconds(60), Duration.ofSeconds(60), Map.of(), false,
                Duration.ofHours(18), Duration.ofMinutes(3));
    }
}
