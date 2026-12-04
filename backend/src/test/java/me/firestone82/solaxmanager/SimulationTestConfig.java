package me.firestone82.solaxmanager;

import me.firestone82.solaxmanager.gpio.ConnectionSwitch;
import me.firestone82.solaxmanager.gpio.SimulatedConnectionSwitch;
import me.firestone82.solaxmanager.gpio.SupplyState;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.modbus.ModbusTransport;
import me.firestone82.solaxmanager.inverter.sim.SimulatedInverter;
import me.firestone82.solaxmanager.inverter.sim.SimulatedModbusTransport;
import me.firestone82.solaxmanager.inverter.sim.SimulatedSolaxCloud;
import me.firestone82.solaxmanager.inverter.sim.SimulationProperties;
import me.firestone82.solaxmanager.prices.PriceSource;
import me.firestone82.solaxmanager.prices.SimulatedPriceSource;
import me.firestone82.solaxmanager.weather.SimulatedWeatherSource;
import me.firestone82.solaxmanager.weather.WeatherSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;

/**
 * Test doubles for everything outside the application: one simulated inverter behind both the
 * Modbus transport and the cloud, made-up prices and weather, and a supply switch the tests flip.
 * They replace the real implementations, which the application itself always uses.
 */
@TestConfiguration(proxyBeanMethods = false)
public class SimulationTestConfig {

    @Bean
    public SimulatedInverter simulatedInverter(Clock clock, SimulationProperties properties) {
        return new SimulatedInverter(clock, properties);
    }

    @Bean
    @Primary
    public ModbusTransport simulatedModbusTransport(SimulatedInverter inverter) {
        return new SimulatedModbusTransport(inverter);
    }

    @Bean
    @Primary
    public SolaxCloud simulatedSolaxCloud(SimulatedInverter inverter, Clock clock, SimulationProperties properties) {
        return new SimulatedSolaxCloud(inverter, clock, properties.cloudDelay());
    }

    @Bean
    @Primary
    public PriceSource simulatedPriceSource(Clock clock) {
        return new SimulatedPriceSource(clock);
    }

    @Bean
    @Primary
    public WeatherSource simulatedWeatherSource(Clock clock) {
        return new SimulatedWeatherSource(clock);
    }

    @Bean
    @Primary
    public ConnectionSwitch simulatedConnectionSwitch() {
        return new SimulatedConnectionSwitch(SupplyState.HIGH);
    }
}
