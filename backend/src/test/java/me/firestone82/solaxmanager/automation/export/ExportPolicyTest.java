package me.firestone82.solaxmanager.automation.export;

import me.firestone82.solaxmanager.TestProperties;
import me.firestone82.solaxmanager.common.TimeOfDay;
import me.firestone82.solaxmanager.gpio.SupplyState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExportPolicyTest {

    private final ExportProperties props = TestProperties.export();

    private Integer decide(String time, SupplyState supply, Integer currentLimit, List<Double> prices, Double middayQuality) {
        return decide(time, supply, currentLimit, prices, middayQuality, false);
    }

    private Integer decide(String time, SupplyState supply, Integer currentLimit, List<Double> prices,
                           Double middayQuality, boolean discharging) {
        return ExportPolicy.decide(props, new ExportPolicy.Input(TimeOfDay.of(time), supply, currentLimit, prices,
                () -> middayQuality, discharging)).target();
    }

    @Test
    void outsideActiveHoursNothingChanges() {
        assertThat(decide("05:45", SupplyState.HIGH, 3950, List.of(-1.0, -1.0), null)).isNull();
        assertThat(decide("21:15", SupplyState.HIGH, 3950, List.of(-1.0, -1.0), null)).isNull();
        assertThat(decide("21:00", SupplyState.HIGH, 3950, List.of(-1.0, -1.0), null)).isEqualTo(20);
    }

    @Test
    void lowPriceClosesExportToTheMeteredGrid() {
        assertThat(decide("10:00", SupplyState.HIGH, 3950, List.of(0.4, 2.0), null)).isEqualTo(20);
        assertThat(decide("10:00", SupplyState.HIGH, 3950, List.of(-0.3, 2.0), null)).isEqualTo(20);
    }

    @Test
    void hysteresisKeepsExportClosedUntilThePriceIsClearlyBack() {
        // closed, price back above close-below but under open-at: stays closed
        assertThat(decide("10:00", SupplyState.HIGH, 20, List.of(0.6, 0.9), null)).isEqualTo(20);
        // closed, current above open-at but the next quarter not: stays closed
        assertThat(decide("10:00", SupplyState.HIGH, 20, List.of(0.9, 0.7), null)).isEqualTo(20);
        // closed, two quarters at or above open-at: opens
        assertThat(decide("10:00", SupplyState.HIGH, 20, List.of(0.8, 1.2), null)).isEqualTo(3950);
        // open, price between the thresholds: stays open
        assertThat(decide("10:00", SupplyState.HIGH, 3950, List.of(0.6, 0.4), null)).isEqualTo(3950);
    }

    @Test
    void secondSupplyIgnoresThePrice() {
        assertThat(decide("10:00", SupplyState.LOW, 20, List.of(-2.0, -2.0), null)).isEqualTo(3950);
        assertThat(decide("10:00", SupplyState.LOW, 3950, List.of(), null)).isEqualTo(3950);
    }

    @Test
    void unknownPriceOnTheMeteredGridChangesNothing() {
        assertThat(decide("10:00", SupplyState.HIGH, 3950, List.of(), null)).isNull();
    }

    @Test
    void middayReductionOnlyOnTheSecondSupplyWhenReallySunny() {
        assertThat(decide("12:30", SupplyState.LOW, 3950, List.of(), 1.5)).isEqualTo(2000);
        assertThat(decide("12:30", SupplyState.LOW, 3950, List.of(), 2.2)).isEqualTo(2000);
        assertThat(decide("12:30", SupplyState.LOW, 3950, List.of(), 2.3)).isEqualTo(3950);
        assertThat(decide("14:00", SupplyState.LOW, 3950, List.of(), 1.5)).isEqualTo(3950);
    }

    @Test
    void theMeteredGridIsNeverReducedAtMidday() {
        assertThat(decide("12:30", SupplyState.HIGH, 3950, List.of(3.0, 3.0), 1.5)).isEqualTo(3950);
        // a limit reduced before is opened again
        assertThat(decide("12:30", SupplyState.HIGH, 2000, List.of(3.0, 3.0), 1.5)).isEqualTo(3950);
        // a closed limit stays closed, midday or not
        assertThat(decide("12:30", SupplyState.HIGH, 3950, List.of(0.1, 0.1), 1.5)).isEqualTo(20);
    }

    @Test
    void aRunningSaleKeepsExportOpen() {
        assertThat(decide("19:00", SupplyState.HIGH, 20, List.of(0.1, 0.1), null, true)).isEqualTo(3950);
    }
}
