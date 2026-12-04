package me.firestone82.solaxmanager.automation.selling;

import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.gpio.ConnectionSwitch;
import me.firestone82.solaxmanager.gpio.SimulatedConnectionSwitch;
import me.firestone82.solaxmanager.gpio.SupplyState;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SellingModuleIT extends IntegrationTestBase {

    @Autowired
    SellingModule selling;

    @Autowired
    SellingPlanRepository plans;

    @Autowired
    RemoteControlService remote;

    @Autowired
    ConnectionSwitch connectionSwitch;

    @Autowired
    Clock clock;

    @AfterEach
    void restoreSupply() {
        ((SimulatedConnectionSwitch) connectionSwitch).set(SupplyState.HIGH);
    }

    @Test
    void manualWindowStartsRemoteDischargeAndCanBeCancelled() {
        simulator.setSoc(45); // below min-battery, but a manual window ignores it
        Instant now = clock.instant();

        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofMinutes(30)));
        selling.startWindow(plan.id());

        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.RUNNING);
        assertThat(remote.active()).isPresent();
        assertThat(simulator.remoteActive()).isTrue();

        selling.cancel("manual");

        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.CANCELLED);
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void aSaleCanStopAboveTheReserve() {
        simulator.setSoc(80);
        Instant now = clock.instant();

        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofHours(1)), 3000, 70);
        assertThat(plan.stopSoc()).isEqualTo(70);
        assertThat(plan.reason()).contains("do 70 %");
        // 10 % of 11.6 kWh at 0.92 efficiency, well below 1 h at 3 kW
        assertThat(plan.expectedKwh()).isEqualTo(1.07);

        selling.startWindow(plan.id());
        assertThat(remote.active()).isPresent();

        simulator.setSoc(70);
        selling.guard();

        assertThat(remote.active()).isEmpty();
        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.DONE);
    }

    @Test
    void aSaleCannotGoBelowTheReserve() {
        Instant now = clock.instant();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> selling.armManual(now, now.plus(Duration.ofHours(1)), 3000, 30))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rezervy");
    }

    @Test
    void windowAtTheReserveIsSkipped() {
        simulator.setSoc(40);
        Instant now = clock.instant();

        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofMinutes(30)));
        selling.startWindow(plan.id());

        SellingPlan after = plans.findById(plan.id()).orElseThrow();
        assertThat(after.state()).isEqualTo(SellingPlan.State.SKIPPED);
        assertThat(after.reason()).contains("rezerv");
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void switchingToTheSecondSupplyStopsARunningSale() {
        simulator.setSoc(90);
        Instant now = clock.instant();
        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofMinutes(30)));
        selling.startWindow(plan.id());
        assertThat(remote.active()).isPresent();

        ((SimulatedConnectionSwitch) connectionSwitch).set(SupplyState.LOW);

        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.CANCELLED);
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void invalidManualWindowIsRefused() {
        Instant now = clock.instant();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> selling.armManual(now, now.minusSeconds(60)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
