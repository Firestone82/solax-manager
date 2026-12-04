package me.firestone82.solaxmanager;

import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.modbus.ModbusTransport;
import me.firestone82.solaxmanager.inverter.modbus.SafetyShutdown;
import me.firestone82.solaxmanager.inverter.sim.SimulatedInverter;
import me.firestone82.solaxmanager.inverter.sim.SimulatedModbusTransport;
import me.firestone82.solaxmanager.inverter.sim.SimulatedSolaxCloud;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Boots the whole application against the simulated inverter, with a throw-away database and
 * the scheduled checks switched off. The safety shutdown is a mock, so a test can assert it
 * fired without the JVM going down.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(SimulationTestConfig.class)
public abstract class IntegrationTestBase {

    @MockitoBean
    protected SafetyShutdown safety;

    @Autowired
    protected SimulatedInverter simulator;

    @Autowired
    protected SolaxCloud cloud;

    @Autowired
    protected ModbusTransport modbusTransport;

    @Autowired
    protected JdbcClient jdbc;

    @DynamicPropertySource
    static void dataDirectory(DynamicPropertyRegistry registry) throws Exception {
        Path dir = Files.createTempDirectory("solax-manager-test");
        registry.add("app.data-dir", dir::toString);
        registry.add("logs.directory", () -> dir.resolve("logs").toString());
        registry.add("logs.archive-directory", () -> dir.resolve("logs/archive").toString());
    }

    protected SimulatedSolaxCloud simCloud() {
        return (SimulatedSolaxCloud) cloud;
    }

    protected SimulatedModbusTransport simModbus() {
        return (SimulatedModbusTransport) modbusTransport;
    }

    @BeforeEach
    void resetBetweenTests() {
        simCloud().setRejecting(false);
        simCloud().setSwallowing(false);
        simModbus().setFailing(false);
        jdbc.sql("DELETE FROM modbus_write").update();
        jdbc.sql("DELETE FROM remote_session").update();
        jdbc.sql("DELETE FROM selling_plan").update();
        jdbc.sql("DELETE FROM charging_plan").update();
        jdbc.sql("DELETE FROM mode_change").update();
        simulator.exitRemoteControl();
    }

    @AfterEach
    void cleanUp() {
        simCloud().setRejecting(false);
        simCloud().setSwallowing(false);
        simModbus().setFailing(false);
    }
}
