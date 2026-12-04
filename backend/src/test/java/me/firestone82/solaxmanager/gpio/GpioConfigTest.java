package me.firestone82.solaxmanager.gpio;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Off a Raspberry Pi the supply is the configured default - the metered grid unless set otherwise. */
class GpioConfigTest {

    private final GpioConfig config = new GpioConfig();

    @Test
    void withoutAGpioInputTheSupplyIsTheMeteredGrid() {
        ConnectionSwitch none = config.connectionSwitch(new GpioProperties(GpioProperties.Mode.NONE, 17, Duration.ofMillis(500), null));

        assertThat(none.isFixed()).isTrue();
        assertThat(none.state()).isEqualTo(SupplyState.HIGH);
    }

    @Test
    void autoOffARaspberryPiFallsBackToTheDefault() {
        ConnectionSwitch auto = config.connectionSwitch(new GpioProperties(null, 17, Duration.ofMillis(500), SupplyState.LOW));

        if (!GpioConfig.isRaspberryPi()) {
            assertThat(auto.isFixed()).isTrue();
            assertThat(auto.state()).isEqualTo(SupplyState.LOW);
        }
    }
}
