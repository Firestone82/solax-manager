package me.firestone82.solaxmanager.automation.charging;

import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.activity.ActionEntry;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.automation.selling.SellingModule;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.inverter.sim.SimulatedInverter;
import me.firestone82.solaxmanager.prices.PriceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Planned purchases: charging windows started by remote control, ended at their target. */
class ChargingServiceIT extends IntegrationTestBase {

    @Autowired
    ChargingService charging;

    @Autowired
    ChargingPlanRepository plans;

    @Autowired
    SellingModule selling;

    @Autowired
    RemoteControlService remote;

    @Autowired
    Clock clock;

    @Autowired
    PriceService prices;

    @Autowired
    ActionLog actions;

    @Test
    void aWindowStartsAChargeByRemoteControl() {
        simulator.setSoc(50);
        Instant now = clock.instant();

        ChargingPlan plan = charging.arm(now, now.plus(Duration.ofHours(1)), 4000, null, Origin.MANUAL);
        charging.startWindow(plan.id());

        ChargingPlan running = plans.findById(plan.id()).orElseThrow();
        assertThat(running.state()).isEqualTo(ChargingPlan.State.RUNNING);
        assertThat(running.expectedKwh()).isEqualTo(4.0);
        assertThat(running.reason()).contains("4,00 kWh");

        RemoteSession session = remote.active().orElseThrow();
        assertThat(session.origin()).isEqualTo(ChargingService.ID);
        assertThat(session.kind()).isEqualTo(RemoteSession.Kind.CHARGE);
        sleep(400);
        assertThat(simulator.remoteKind()).isEqualTo(SimulatedInverter.RemoteKind.PUSH_POWER);
    }

    @Test
    void aBatteryAlreadyAtTheTargetIsNotCharged() {
        simulator.setSoc(95);
        Instant now = clock.instant();

        ChargingPlan plan = charging.arm(now, now.plus(Duration.ofHours(1)), 4000, 90, Origin.MANUAL);
        charging.startWindow(plan.id());

        ChargingPlan skipped = plans.findById(plan.id()).orElseThrow();
        assertThat(skipped.state()).isEqualTo(ChargingPlan.State.SKIPPED);
        assertThat(skipped.reason()).contains("95 %");
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void theEstimateStopsAtTheTarget() {
        simulator.setSoc(80);
        Instant start = clock.instant().plus(Duration.ofHours(3));

        // 2 h at 5 kW would be 10 kWh, but 80 -> 90 % of 11.6 kWh with 0.92 efficiency is 1.26 kWh
        ChargingPlan plan = charging.arm(start, start.plus(Duration.ofHours(2)), 5000, 90, Origin.MANUAL);

        assertThat(plan.state()).isEqualTo(ChargingPlan.State.ARMED);
        assertThat(plan.expectedKwh()).isEqualTo(1.26);
    }

    @Test
    void aWindowOverlappingASaleIsRefused() {
        Instant start = clock.instant().plus(Duration.ofHours(1));
        selling.armManual(start, start.plus(Duration.ofHours(1)));

        assertThatThrownBy(() -> charging.arm(start.plus(Duration.ofMinutes(30)), start.plus(Duration.ofHours(2)), 4000, null,
                Origin.MANUAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prodejem");
    }

    @Test
    void cancellingARunningWindowEndsTheCharge() {
        simulator.setSoc(40);
        Instant now = clock.instant();
        ChargingPlan plan = charging.arm(now, now.plus(Duration.ofHours(1)), 3000, null, Origin.MANUAL);
        charging.startWindow(plan.id());
        assertThat(remote.active()).isPresent();

        Optional<ChargingPlan> cancelled = charging.cancel(Origin.MANUAL);

        assertThat(cancelled.orElseThrow().state()).isEqualTo(ChargingPlan.State.CANCELLED);
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void aChargeEndedAtItsTargetIsLoggedOnce() {
        simulator.setSoc(80);
        Instant now = clock.instant();
        ChargingPlan plan = charging.arm(now, now.plus(Duration.ofHours(1)), 3000, 90, Origin.MANUAL);
        charging.startWindow(plan.id());

        simulator.setSoc(90);
        charging.guard();

        assertThat(remote.active()).isEmpty();
        assertThat(actions.between(now, now.plus(Duration.ofDays(1)), true, 100)).extracting(ActionEntry::title)
                .contains("Nákup dokončen na 90 %")
                .noneMatch(title -> title.startsWith("Nákup skončil"));
    }

    @Test
    void theCheapestWindowForATargetIsSuggested() {
        simulator.setSoc(50);
        // scheduling is off in tests - without this the prices are there only when another test fetched them
        prices.refresh();

        Optional<ChargingService.Suggestion> suggestion = charging.suggest(80, 5000);

        assertThat(suggestion).isPresent();
        // 30 % of 11.6 kWh / 0.92 = 3.78 kWh -> four quarter hours at 5 kW
        assertThat(suggestion.get().kwh()).isEqualTo(3.78);
        assertThat(Duration.between(suggestion.get().start(), suggestion.get().end())).isLessThanOrEqualTo(Duration.ofHours(1));
        assertThat(suggestion.get().reason()).contains("4 čtvrthodiny");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
