package me.firestone82.solaxmanager.inverter.sim;

import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Behaviour of the simulated inverter used by the {@code dev} profile and the tests.
 */
@ConfigurationProperties("solax.simulation")
public record SimulationProperties(
        int initialSoc,
        WorkMode initialMode,
        double batteryCapacityKwh,
        int pvPeakWatts,
        int baseLoadWatts,
        Duration cloudDelay
) {
}
