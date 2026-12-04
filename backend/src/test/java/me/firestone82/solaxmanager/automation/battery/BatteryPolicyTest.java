package me.firestone82.solaxmanager.automation.battery;

import me.firestone82.solaxmanager.TestProperties;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.season.Season;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static me.firestone82.solaxmanager.automation.battery.BatteryPolicy.Action.NONE;
import static me.firestone82.solaxmanager.automation.battery.BatteryPolicy.Action.TO_FEED_IN;
import static me.firestone82.solaxmanager.automation.battery.BatteryPolicy.Action.TO_SELF_USE;
import static org.assertj.core.api.Assertions.assertThat;

class BatteryPolicyTest {

    private final BatteryProperties props = TestProperties.battery();

    private BatteryPolicy.Action decide(Season season, int hour, boolean dayOff, int soc, WorkMode mode, Double quality) {
        return BatteryPolicy.decide(props, season, hour, dayOff, soc, mode, () -> Optional.ofNullable(quality)).action();
    }

    @Test
    void behindScheduleInFeedInSwitchesToSelfUse() {
        assertThat(decide(Season.SUMMER, 13, false, 45, WorkMode.FEED_IN_PRIORITY, null)).isEqualTo(TO_SELF_USE);
    }

    @Test
    void toleranceCountsAsOnSchedule() {
        assertThat(decide(Season.SUMMER, 14, false, 68, WorkMode.FEED_IN_PRIORITY, null)).isEqualTo(NONE);
        assertThat(decide(Season.SUMMER, 14, false, 67, WorkMode.FEED_IN_PRIORITY, null)).isEqualTo(TO_SELF_USE);
    }

    @Test
    void weekendIncreaseIsCappedAt90() {
        // 13:00 weekend: 50 + 15 = 65
        assertThat(decide(Season.SUMMER, 13, true, 60, WorkMode.FEED_IN_PRIORITY, null)).isEqualTo(TO_SELF_USE);
        // 15:00 weekend: 90 + 15 = 105 -> capped to 90, so 88 is on schedule (tolerance 2)
        assertThat(BatteryPolicy.selfUseTarget(props, 90, true)).isEqualTo(90);
        assertThat(decide(Season.SUMMER, 15, true, 88, WorkMode.FEED_IN_PRIORITY, null)).isEqualTo(NONE);
    }

    @Test
    void selfUseCheckpointLeavesOtherModesAlone() {
        assertThat(decide(Season.SUMMER, 13, false, 10, WorkMode.SELF_USE, null)).isEqualTo(NONE);
        assertThat(decide(Season.SUMMER, 13, false, 10, WorkMode.BACKUP, null)).isEqualTo(NONE);
    }

    @Test
    void aheadAndSunnySwitchesToFeedIn() {
        assertThat(decide(Season.SUMMER, 9, false, 55, WorkMode.SELF_USE, 1.0)).isEqualTo(TO_FEED_IN);
        assertThat(decide(Season.SUMMER, 9, false, 48, WorkMode.SELF_USE, 1.0)).isEqualTo(TO_FEED_IN); // tolerance
        assertThat(decide(Season.SUMMER, 9, false, 47, WorkMode.SELF_USE, 1.0)).isEqualTo(NONE);
    }

    @Test
    void aheadButCloudyStaysInSelfUse() {
        assertThat(decide(Season.SUMMER, 10, false, 80, WorkMode.SELF_USE, 3.5)).isEqualTo(NONE);
    }

    @Test
    void missingForecastChangesNothing() {
        assertThat(decide(Season.SUMMER, 10, false, 80, WorkMode.SELF_USE, null)).isEqualTo(NONE);
    }

    @Test
    void forecastIsOnlyAskedWhenItMatters() {
        AtomicBoolean asked = new AtomicBoolean(false);
        BatteryPolicy.decide(props, Season.SUMMER, 9, false, 30, WorkMode.SELF_USE, () -> {
            asked.set(true);
            return Optional.of(1.0);
        });
        assertThat(asked).isFalse();
    }

    @Test
    void winterHasItsOwnCheckpoints() {
        assertThat(BatteryPolicy.isCheckpoint(props, Season.WINTER, 12)).isTrue();
        assertThat(BatteryPolicy.isCheckpoint(props, Season.WINTER, 15)).isFalse();
        assertThat(BatteryPolicy.isCheckpoint(props, Season.SUMMER, 12)).isFalse();
        assertThat(decide(Season.WINTER, 12, false, 40, WorkMode.FEED_IN_PRIORITY, null)).isEqualTo(TO_SELF_USE);
        assertThat(decide(Season.WINTER, 10, false, 62, WorkMode.SELF_USE, 1.5)).isEqualTo(TO_FEED_IN);
    }
}
