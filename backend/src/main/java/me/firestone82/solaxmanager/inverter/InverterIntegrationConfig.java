package me.firestone82.solaxmanager.inverter;

import me.firestone82.solaxmanager.common.IntegrationMode;
import me.firestone82.solaxmanager.inverter.cloud.DisabledSolaxCloud;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloudClient;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloudProperties;
import me.firestone82.solaxmanager.inverter.modbus.ModbusException;
import me.firestone82.solaxmanager.inverter.modbus.ModbusProperties;
import me.firestone82.solaxmanager.inverter.modbus.ModbusTcpTransport;
import me.firestone82.solaxmanager.inverter.modbus.ModbusTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Clock;

/**
 * Picks the real implementation of each transport, or a disabled one, from the configured mode.
 */
@Configuration
public class InverterIntegrationConfig {

    private static final Logger log = LoggerFactory.getLogger(InverterIntegrationConfig.class);

    @Bean
    public ModbusTransport modbusTransport(ModbusProperties properties) {
        return switch (properties.mode()) {
            case REAL -> new ModbusTcpTransport(properties.host(), properties.port(), properties.timeout());
            case DISABLED -> new DisabledModbusTransport();
        };
    }

    @Bean
    public SolaxCloud solaxCloud(SolaxCloudProperties properties, RestClient.Builder restClient, Clock clock) {
        if (properties.mode() == IntegrationMode.REAL) {
            if (properties.isConfigured()) {
                return new SolaxCloudClient(properties, restClient, clock);
            }

            log.warn("SolaX Cloud credentials are not set (client id, secret, inverter serial) - cloud disabled; "
                    + "remote control, selling and charging will use the Modbus fallback");
        }

        return new DisabledSolaxCloud();
    }

    private static final class DisabledModbusTransport implements ModbusTransport {
        @Override
        public int[] readHolding(int unitId, int address, int count) {
            throw new ModbusException("Modbus is disabled", false);
        }

        @Override
        public int[] readInput(int unitId, int address, int count) {
            throw new ModbusException("Modbus is disabled", false);
        }

        @Override
        public void writeSingle(int unitId, int address, int value) {
            throw new ModbusException("Modbus is disabled", false);
        }

        @Override
        public boolean isOpen() {
            return false;
        }

        @Override
        public void open() {
            throw new ModbusException("Modbus is disabled", false);
        }

        @Override
        public void close() {
        }
    }
}
