package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.modbus.WriteBudget;
import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.inverter.sim.SimulatedInverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Work mode changes as remote control windows: no setting written, the inverter goes back on
 * its own; a persistent write with a restore only when the cloud cannot do it.
 */
class ModeWindowIT extends IntegrationTestBase {

    @Autowired
    ModeService modes;

    @Autowired
    RemoteControlService remote;

    @Autowired
    WriteBudget budget;

    @Autowired
    Clock clock;

    @BeforeEach
    void baseMode() {
        simulator.setWorkMode(WorkMode.SELF_USE);
    }

    @Test
    void feedInIsAWindowOverTheCloudAndWritesNothing() {
        Instant until = clock.instant().plus(Duration.ofHours(2));

        ControlResult result = modes.apply(WorkMode.FEED_IN_PRIORITY, until, Origin.WEATHER, false);
        sleep(400); // the simulated cloud delivers after a short queue

        assertThat(result.transport()).isEqualTo(Transport.CLOUD);
        assertThat(simulator.remoteKind()).isEqualTo(SimulatedInverter.RemoteKind.PUSH_ZERO);
        assertThat(simulator.workMode()).isEqualTo(WorkMode.SELF_USE);
        assertThat(budget.used()).isZero();

        ModeService.Effective effective = modes.effective();
        assertThat(effective.mode()).isEqualTo(WorkMode.FEED_IN_PRIORITY);
        assertThat(effective.persistent()).isEqualTo(WorkMode.SELF_USE);
        assertThat(effective.window().managed()).isFalse();
    }

    @Test
    void backupUsesChargeOnlyAndAskingAgainExtendsTheWindow() {
        Instant first = clock.instant().plus(Duration.ofHours(1));
        modes.apply(WorkMode.BACKUP, first, Origin.WEATHER, false);
        sleep(400);
        assertThat(simulator.remoteKind()).isEqualTo(SimulatedInverter.RemoteKind.CHARGE_ONLY);

        Instant later = clock.instant().plus(Duration.ofHours(3));
        ControlResult extended = modes.apply(WorkMode.BACKUP, later, Origin.WEATHER, false);

        assertThat(extended.changed()).isTrue();
        assertThat(extended.message()).contains("prodlouženo");
        assertThat(remote.active().orElseThrow().endsAt()).isAfter(first.plus(Duration.ofMinutes(90)));
    }

    @Test
    void askingForTheBaseModeEndsTheWindow() {
        modes.apply(WorkMode.FEED_IN_PRIORITY, clock.instant().plus(Duration.ofHours(2)), Origin.BATTERY, false);
        sleep(400);

        ControlResult back = modes.apply(WorkMode.SELF_USE, null, Origin.BATTERY, false);
        sleep(400);

        assertThat(back.changed()).isTrue();
        assertThat(remote.active()).isEmpty();
        assertThat(simulator.remoteActive()).isFalse();
        assertThat(modes.effective().mode()).isEqualTo(WorkMode.SELF_USE);
    }

    @Test
    void withoutTheCloudTheModeIsWrittenAndRestoredAfterTheWindow() {
        simCloud().setRejecting(true);

        ControlResult result = modes.apply(WorkMode.BACKUP, clock.instant().plus(Duration.ofMillis(300)), Origin.WEATHER, false);

        assertThat(result.transport()).isEqualTo(Transport.MODBUS);
        assertThat(simulator.workMode()).isEqualTo(WorkMode.BACKUP);
        RemoteSession window = remote.active().orElseThrow();
        assertThat(window.managed()).isTrue();
        assertThat(window.restoreMode()).isEqualTo(WorkMode.SELF_USE);

        sleep(400);
        remote.guard();

        assertThat(simulator.workMode()).isEqualTo(WorkMode.SELF_USE);
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void automationDoesNotInterruptASaleButAPersonDoes() {
        remote.start(RemoteControlService.Request.discharge(4600, Duration.ofMinutes(30)), Origin.SELLING);

        ControlResult automatic = modes.apply(WorkMode.FEED_IN_PRIORITY, null, Origin.WEATHER, false);
        assertThat(automatic.outcome()).isEqualTo(ControlResult.Outcome.UNCHANGED);
        assertThat(remote.active().orElseThrow().isDischarge()).isTrue();

        ControlResult manual = modes.apply(WorkMode.BACKUP, null, Origin.MANUAL, true);
        assertThat(manual.changed()).isTrue();
        assertThat(remote.active().orElseThrow().isModeWindow()).isTrue();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
