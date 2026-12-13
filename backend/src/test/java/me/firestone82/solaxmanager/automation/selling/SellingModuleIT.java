package me.firestone82.solaxmanager.automation.selling;

import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.activity.ActionEntry;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.automation.charging.ChargingPlan;
import me.firestone82.solaxmanager.automation.charging.ChargingPlanRepository;
import me.firestone82.solaxmanager.common.Origin;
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
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;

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
    ChargingPlanRepository chargingPlans;

    @Autowired
    Clock clock;

    @Autowired
    ActionLog actions;

    @Autowired
    me.firestone82.solaxmanager.gpio.SupplyService supply;

    private List<String> titlesSince(Instant from) {
        return actions.between(from, from.plus(Duration.ofDays(1)), true, 100).stream().map(ActionEntry::title).toList();
    }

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
    void aSaleStoppedAtItsFloorIsLoggedOnce() {
        simulator.setSoc(80);
        Instant now = clock.instant();
        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofHours(1)), 3000, 70);
        selling.startWindow(plan.id());

        simulator.setSoc(70);
        selling.guard();

        // not followed by "Prodej skončil" for the same stop
        assertThat(titlesSince(now)).filteredOn(title -> title.startsWith("Prodej")).containsExactly("Prodej ukončen na 70 %");
    }

    @Test
    void aCancelledSaleIsLoggedOnce() {
        simulator.setSoc(80);
        Instant now = clock.instant();
        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofHours(1)));
        selling.startWindow(plan.id());

        selling.cancel(Origin.MANUAL);

        assertThat(titlesSince(now)).noneMatch(title -> title.startsWith("Prodej skončil")).contains("Prodej zrušen");
    }

    @Test
    void aSingleReadingFarBelowTheFloorDoesNotStopTheSale() {
        simulator.setSoc(65);
        Instant now = clock.instant();
        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofHours(1)));
        selling.startWindow(plan.id());

        simulator.setSoc(4);
        selling.guard();
        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.RUNNING);
        assertThat(remote.active()).isPresent();

        // the next reading is plausible again: the glitch is forgotten
        simulator.setSoc(60);
        selling.guard();
        simulator.setSoc(4);
        selling.guard();
        assertThat(remote.active()).isPresent();

        // read twice in a row: it is real
        selling.guard();
        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.DONE);
        assertThat(remote.active()).isEmpty();
    }

    @Test
    void theChartShowsAWindowOnlyAsFarAsItRan() {
        simulator.setSoc(80);
        Instant now = clock.instant();
        SellingPlan plan = selling.armManual(now, now.plus(Duration.ofHours(1)), 3000, 70);
        selling.startWindow(plan.id());
        simulator.setSoc(70);
        selling.guard();

        Instant stoppedAt = plans.findById(plan.id()).orElseThrow().updatedAt();
        PlannedAction bar = selling.plannedActions(plan.day()).stream()
                .filter(action -> action.until() != null).findFirst().orElseThrow();
        assertThat(bar.until()).isEqualTo(stoppedAt).isBefore(plan.end());
    }

    @Test
    void aCancelledWindowShowsThePartThatRan() {
        simulator.setSoc(80);
        Instant now = clock.instant();
        SellingPlan ran = selling.armManual(now, now.plus(Duration.ofHours(1)));
        selling.startWindow(ran.id());
        selling.cancel(Origin.MANUAL);

        List<PlannedAction> bars = selling.plannedActions(ran.day()).stream().filter(action -> action.until() != null).toList();
        assertThat(bars).singleElement().satisfies(bar -> {
            assertThat(bar.title()).contains("zrušeno");
            assertThat(bar.until()).isBefore(ran.end());
        });

        // one cancelled before its start never ran - nothing to draw
        selling.armManual(now.plus(Duration.ofHours(2)), now.plus(Duration.ofHours(3)));
        selling.cancel(Origin.MANUAL);
        assertThat(selling.plannedActions(ran.day()).stream().filter(action -> action.until() != null)).hasSize(1);
    }

    @Test
    void aBounceOfTheSupplySwitchIsNotAChange() {
        Instant now = clock.instant();
        int before = supply.between(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(1))).size();

        ((SimulatedConnectionSwitch) connectionSwitch).bounce();

        assertThat(supply.between(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)))).hasSize(before);
        assertThat(titlesSince(now)).noneMatch(title -> title.startsWith("Přepínač přípojky"));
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

    // ------------------------------------------------------------------ morning sale

    /** Tomorrow, so the night charge and the morning window are ahead whenever the test runs. */
    private LocalDate tomorrow() {
        return LocalDate.now(clock).plusDays(1);
    }

    private Instant at(LocalDate day, int hour, int minute) {
        return ZonedDateTime.of(day, LocalTime.of(hour, minute), clock.getZone()).toInstant();
    }

    /** Morning prices of {@code day} from 06:00, one per quarter hour. */
    private void morningPrices(LocalDate day, double... prices) {
        jdbc.sql("DELETE FROM price_slot WHERE day = ?").param(day.toString()).update();
        for (int i = 0; i < prices.length; i++) {
            Instant start = at(day, 6, 0).plus(Duration.ofMinutes(15L * i));
            jdbc.sql("INSERT INTO price_slot (start_ts, end_ts, day, price_czk) VALUES (?, ?, ?, ?)")
                    .params(start.toEpochMilli(), start.plus(Duration.ofMinutes(15)).toEpochMilli(), day.toString(), prices[i])
                    .update();
        }
    }

    private List<ChargingPlan> openCharges() {
        return chargingPlans.open();
    }

    @Test
    void anExpensiveMorningBuysAtNightAndSellsIntoThePeak() {
        simulator.setSoc(45);
        LocalDate day = tomorrow();
        // 06:00 ... the peak 13-14 Kč from 07:30 to 08:30
        morningPrices(day, 5, 5, 6, 7, 8, 9, 13, 13.5, 14, 13.2, 9, 7, 6, 5, 5, 5);

        SellingPlan plan = selling.planMorning(day, false);

        assertThat(plan.kind()).isEqualTo(SellingPlan.Kind.MORNING);
        assertThat(plan.state()).isEqualTo(SellingPlan.State.ARMED);
        assertThat(plan.manual()).isFalse();
        assertThat(plan.start()).isEqualTo(at(day, 7, 30));
        assertThat(plan.end()).isEqualTo(at(day, 8, 30));
        assertThat(plan.reason()).contains("nákup 01:00–05:00 do 100 %");

        List<ChargingPlan> charges = openCharges();
        assertThat(charges).hasSize(1);
        ChargingPlan charge = charges.getFirst();
        assertThat(charge.origin()).isEqualTo(SellingModule.ID);
        assertThat(charge.start()).isEqualTo(at(day, 1, 0));
        assertThat(charge.end()).isEqualTo(at(day, 5, 0));
        assertThat(charge.targetSoc()).isEqualTo(100);
        assertThat(charge.power()).isEqualTo(3000);

        // planned once - the scheduled run and the startup check do not plan it again
        assertThat(selling.planMorning(day, false).id()).isEqualTo(plan.id());
        assertThat(openCharges()).hasSize(1);
    }

    @Test
    void aMorningBelowTheMinimumBuysNothing() {
        LocalDate day = tomorrow();
        // 11.5 Kč would sell in the evening, the morning needs 12
        morningPrices(day, 5, 6, 8, 10, 11, 11.5, 11.5, 11, 9, 7, 6, 5, 5, 5, 5, 5);

        SellingPlan plan = selling.planMorning(day, false);

        assertThat(plan.kind()).isEqualTo(SellingPlan.Kind.MORNING);
        assertThat(plan.state()).isEqualTo(SellingPlan.State.REJECTED);
        assertThat(plan.reason()).contains("pod minimem 12,00");
        assertThat(openCharges()).isEmpty();
    }

    @Test
    void nothingIsBoughtForTheMorningOnTheSecondSupply() {
        ((SimulatedConnectionSwitch) connectionSwitch).set(SupplyState.LOW);
        LocalDate day = tomorrow();
        morningPrices(day, 5, 5, 6, 7, 8, 9, 13, 13.5, 14, 13.2, 9, 7, 6, 5, 5, 5);

        SellingPlan plan = selling.planMorning(day, false);

        assertThat(plan.state()).isEqualTo(SellingPlan.State.REJECTED);
        assertThat(plan.reason()).contains("druhou přípojku");
        assertThat(openCharges()).isEmpty();
    }

    @Test
    void switchingToTheSecondSupplyCancelsTheMorningChargeToo() {
        simulator.setSoc(45);
        LocalDate day = tomorrow();
        morningPrices(day, 5, 5, 6, 7, 8, 9, 13, 13.5, 14, 13.2, 9, 7, 6, 5, 5, 5);
        SellingPlan plan = selling.planMorning(day, false);
        assertThat(openCharges()).hasSize(1);

        ((SimulatedConnectionSwitch) connectionSwitch).set(SupplyState.LOW);

        assertThat(plans.findById(plan.id()).orElseThrow().state()).isEqualTo(SellingPlan.State.CANCELLED);
        assertThat(openCharges()).isEmpty();
    }

    @Test
    void cancellingTheMorningSaleCancelsItsCharge() {
        simulator.setSoc(45);
        LocalDate day = tomorrow();
        morningPrices(day, 5, 5, 6, 7, 8, 9, 13, 13.5, 14, 13.2, 9, 7, 6, 5, 5, 5);
        selling.planMorning(day, false);
        assertThat(openCharges()).hasSize(1);

        selling.cancel(Origin.MANUAL);

        assertThat(openCharges()).isEmpty();
    }

    @Test
    void aChargePlannedFromTheDashboardIsLeftAlone() {
        simulator.setSoc(45);
        LocalDate day = tomorrow();
        morningPrices(day, 5, 5, 6, 7, 8, 9, 13, 13.5, 14, 13.2, 9, 7, 6, 5, 5, 5);
        Instant now = clock.instant();
        chargingPlans.insert(LocalDate.now(clock), now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(2)), 4000, null,
                null, null, null, ChargingPlan.State.ARMED, "ručně", Origin.MANUAL);

        SellingPlan plan = selling.planMorning(day, false);

        assertThat(plan.state()).isEqualTo(SellingPlan.State.ARMED);
        assertThat(plan.reason()).contains("nákup naplánovaný z nástěnky zůstává");
        assertThat(openCharges()).singleElement().extracting(ChargingPlan::origin).isEqualTo(Origin.MANUAL);
    }
}
