package me.firestone82.solaxmanager.automation.selling;

import me.firestone82.solaxmanager.TestProperties;
import me.firestone82.solaxmanager.prices.PriceSlot;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SellingPlannerTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Prague");
    private static final Instant START = ZonedDateTime.of(2026, 12, 2, 16, 0, 0, 0, ZONE).toInstant();

    private final SellingProperties props = TestProperties.selling();

    private static List<PriceSlot> slots(double... prices) {
        List<PriceSlot> list = new ArrayList<>();
        for (int i = 0; i < prices.length; i++) {
            Instant start = START.plus(Duration.ofMinutes(15L * i));
            list.add(new PriceSlot(start, start.plus(Duration.ofMinutes(15)), prices[i], null, null));
        }
        return list;
    }

    private static Instant at(int quarter) {
        return START.plus(Duration.ofMinutes(15L * quarter));
    }

    @Test
    void peakBelowMinimumPlansNothing() {
        SellingPlanner.Plan plan = SellingPlanner.plan(props, slots(3, 5, 7.9, 6), 95, 3950, ZONE);
        assertThat(plan.armed()).isFalse();
        assertThat(plan.reason()).contains("pod minimem");
    }

    @Test
    void windowIsSizedByTheBatteryAndPlacedOnThePlateau() {
        // 95 % -> (95-40) % of 11.6 kWh * 0.92 = 5.87 kWh; at 4.6 kW = 1.15 kWh per quarter -> 5 quarters
        double[] prices = {4, 6, 9, 10, 10.5, 11, 10.8, 10, 9.6, 6, 4};
        SellingPlanner.Plan plan = SellingPlanner.plan(props, slots(prices), 95, 3950, ZONE);

        assertThat(plan.armed()).isTrue();
        // plateau: >= max(11 - 1.5, 8) = 9.5 -> quarters 3..8 (10, 10.5, 11, 10.8, 10, 9.6)
        // best 5 of those: 3..7 = 52.3 vs 4..8 = 51.9 -> starts at quarter 3
        assertThat(plan.start()).isEqualTo(at(3));
        assertThat(plan.end()).isEqualTo(at(8));
        assertThat(plan.peak().price()).isEqualTo(11);
    }

    @Test
    void laterPlacementWinsOnATie() {
        // flat plateau of 6, battery covers 2 -> the last two
        SellingPlanner.Plan plan = SellingPlanner.plan(props, slots(9, 9, 9, 9, 9, 9), 62, 3950, ZONE);
        assertThat(plan.armed()).isTrue();
        assertThat(plan.end()).isEqualTo(at(6));
        assertThat(Duration.between(plan.start(), plan.end())).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void plateauNeverDropsBelowTheMinimumPrice() {
        // peak 8.5, tolerance would allow 7.0 but the minimum is 8.0
        SellingPlanner.Plan plan = SellingPlanner.plan(props, slots(7.5, 8.0, 8.5, 7.9), 95, 3950, ZONE);
        assertThat(plan.armed()).isTrue();
        assertThat(plan.start()).isEqualTo(at(1));
        assertThat(plan.end()).isEqualTo(at(3));
    }

    @Test
    void minBatteryIsTheFloorForSizing() {
        // SOC unknown or low -> sized for min-battery 50 %: 10 % = 1.07 kWh < one quarter at 4.6 kW
        SellingPlanner.Plan plan = SellingPlanner.plan(props, slots(9, 10, 9), 30, 3950, ZONE);
        assertThat(plan.armed()).isFalse();
        assertThat(plan.reason()).contains("vystačí jen na 0 čtvrthodin");
    }

    @Test
    void slotsCoveredRoundsDown() {
        assertThat(SellingPlanner.slotsCoveredBy(2.3, 4600)).isEqualTo(2);
        assertThat(SellingPlanner.slotsCoveredBy(2.29, 4600)).isEqualTo(1);
    }
}
