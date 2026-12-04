package me.firestone82.solaxmanager.inverter.modbus;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Local Modbus TCP link to the inverter.
 *
 * @param mode                   real inverter, simulation, or no Modbus at all
 * @param host                   inverter (or RS485 gateway) address
 * @param port                   Modbus TCP port
 * @param unitId                 Modbus unit id
 * @param password               advanced password that unlocks writes
 * @param requestDelay           minimum spacing between two requests
 * @param idleTimeout            a connection idle longer than this is re-opened before use
 * @param timeout                connect/read timeout of a single request
 * @param failFast               stop the application when the inverter is unreachable at start-up
 * @param maxConsecutiveFailures failed requests in a row that stop the application
 * @param maxWritesPerWindow     writes allowed within {@code writeWindow}
 * @param writeWindow            sliding window of the write budget
 */
@ConfigurationProperties("solax.modbus")
public record ModbusProperties(
        IntegrationMode mode,
        String host,
        int port,
        int unitId,
        int password,
        Duration requestDelay,
        Duration idleTimeout,
        Duration timeout,
        boolean failFast,
        int maxConsecutiveFailures,
        int maxWritesPerWindow,
        Duration writeWindow
) {
}
