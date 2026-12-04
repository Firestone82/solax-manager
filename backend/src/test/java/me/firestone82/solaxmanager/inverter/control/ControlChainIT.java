package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.modbus.WriteBudget;
import me.firestone82.solaxmanager.inverter.model.ManualMode;
import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Cloud first, verified over Modbus, Modbus as the fallback - and the safety limits.
 */
class ControlChainIT extends IntegrationTestBase {

    @Autowired
    InverterService inverter;

    @Autowired
    RemoteControlService remote;

    @Autowired
    WriteBudget budget;

    @Test
    void workModeGoesThroughTheCloudAndIsVerifiedOverModbus() {
        simulator.setWorkMode(WorkMode.SELF_USE);

        ControlResult result = inverter.setWorkMode(WorkMode.FEED_IN_PRIORITY, Origin.MANUAL);

        assertThat(result.changed()).isTrue();
        assertThat(result.transport()).isEqualTo(Transport.CLOUD);
        assertThat(result.verified()).isTrue();
        assertThat(simulator.workMode()).isEqualTo(WorkMode.FEED_IN_PRIORITY);
        assertThat(budget.used()).isZero();
    }

    @Test
    void refusedCloudCommandFallsBackToModbus() {
        simulator.setWorkMode(WorkMode.SELF_USE);
        simCloud().setRejecting(true);

        ControlResult result = inverter.setWorkMode(WorkMode.BACKUP, Origin.MANUAL);

        assertThat(result.transport()).isEqualTo(Transport.MODBUS);
        assertThat(simulator.workMode()).isEqualTo(WorkMode.BACKUP);
        assertThat(budget.used()).isEqualTo(1);
    }

    @Test
    void cloudCommandThatNeverArrivesFallsBackToModbusAfterTheTimeout() {
        simulator.setWorkMode(WorkMode.SELF_USE);
        simCloud().setSwallowing(true);

        ControlResult result = inverter.setWorkMode(WorkMode.FEED_IN_PRIORITY, Origin.MANUAL);

        assertThat(result.transport()).isEqualTo(Transport.MODBUS);
        assertThat(result.message()).contains("cloud nedoručil");
        assertThat(simulator.workMode()).isEqualTo(WorkMode.FEED_IN_PRIORITY);
    }

    @Test
    void nothingIsWrittenWhenTheValueIsAlreadySet() {
        simulator.setWorkMode(WorkMode.SELF_USE);
        assertThat(inverter.setWorkMode(WorkMode.SELF_USE, Origin.MANUAL).outcome())
                .isEqualTo(ControlResult.Outcome.UNCHANGED);

        simulator.setExportLimit(3950);
        assertThat(inverter.setExportLimit(3950, Origin.MANUAL).outcome()).isEqualTo(ControlResult.Outcome.UNCHANGED);
        assertThat(budget.used()).isZero();
    }

    @Test
    void exportLimitFallsBackToModbusOnAHybrid() {
        simulator.setExportLimit(3950);

        ControlResult result = inverter.setExportLimit(20, Origin.EXPORT);

        assertThat(result.transport()).isEqualTo(Transport.MODBUS);
        assertThat(simulator.exportLimit()).isEqualTo(20);
    }

    @Test
    void remoteDischargeRunsOverTheCloud() {
        RemoteControlService.StartResult started = remote.start(
                RemoteControlService.Request.discharge(4600, Duration.ofMinutes(30)), Origin.SELLING);

        assertThat(started.result().transport()).isEqualTo(Transport.CLOUD);
        assertThat(started.session().transport()).isEqualTo(Transport.CLOUD);
        assertThat(simulator.remoteActive()).isTrue();
        assertThat(budget.used()).isZero();

        ControlResult exit = remote.exit(Origin.MANUAL, "test");
        assertThat(exit.ok()).isTrue();
        assertThat(simulator.remoteActive()).isFalse();
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void remoteDischargeFallsBackToManualModeAndIsEndedByTheApplication() {
        simulator.setWorkMode(WorkMode.FEED_IN_PRIORITY);
        simulator.setSoc(80);
        simCloud().setRejecting(true);

        RemoteControlService.StartResult started = remote.start(
                RemoteControlService.Request.discharge(4600, Duration.ofMillis(300)), Origin.SELLING);

        assertThat(started.result().transport()).isEqualTo(Transport.MODBUS);
        assertThat(simulator.workMode()).isEqualTo(WorkMode.MANUAL);
        assertThat(simulator.manualMode()).isEqualTo(ManualMode.FORCE_DISCHARGE);
        assertThat(started.session().restoreMode()).isEqualTo(WorkMode.FEED_IN_PRIORITY);

        // time is up -> the guard restores the previous mode
        sleep(400);
        remote.guard();

        assertThat(simulator.workMode()).isEqualTo(WorkMode.FEED_IN_PRIORITY);
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void everyDischargeStopsAtTheReserve() {
        simCloud().setRejecting(true);
        simulator.setWorkMode(WorkMode.SELF_USE);
        simulator.setSoc(70);
        remote.start(RemoteControlService.Request.discharge(4600, Duration.ofHours(1)), Origin.MANUAL);

        simulator.setSoc(40);
        remote.guard();

        assertThat(remote.active()).isEmpty();
        assertThat(simulator.workMode()).isEqualTo(WorkMode.SELF_USE);
    }

    @Test
    void writeBudgetStopsTheApplication() {
        simCloud().setRejecting(true);

        for (int i = 0; i < 10; i++) {
            inverter.setExportLimit(simulator.exportLimit() == 20 ? 3950 : 20, Origin.MANUAL);
        }
        verify(safety, never()).shutdown(anyString());
        assertThat(budget.used()).isEqualTo(10);

        ControlResult eleventh = inverter.setExportLimit(simulator.exportLimit() == 20 ? 3950 : 20, Origin.MANUAL);

        assertThat(eleventh.ok()).isFalse();
        verify(safety).shutdown(anyString());
    }

    @Test
    void consecutiveModbusFailuresStopTheApplication() {
        simModbus().setFailing(true);

        for (int i = 0; i < 3; i++) {
            inverter.currentWorkMode();
        }

        verify(safety, atLeastOnce()).shutdown(anyString());
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
