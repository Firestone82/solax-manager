package me.firestone82.solaxmanager.gpio;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param mode                AUTO - the GPIO input on a Raspberry Pi, the default state anywhere else;
 *                            PI4J - the GPIO input, the default state only if it cannot be opened;
 *                            NONE - always the default state
 * @param connectionSwitchPin BCM number of the supply switch input (17 = physical pin 11)
 * @param debounce            how long the input has to settle
 * @param defaultState        what is reported without a GPIO input - HIGH, the metered grid, as if
 *                            the second supply were disconnected
 */
@ConfigurationProperties("gpio")
public record GpioProperties(Mode mode, int connectionSwitchPin, Duration debounce, SupplyState defaultState) {

    public enum Mode {AUTO, PI4J, NONE}

    public GpioProperties {
        if (mode == null) {
            mode = Mode.AUTO;
        }
        if (defaultState == null) {
            defaultState = SupplyState.HIGH;
        }
    }
}
