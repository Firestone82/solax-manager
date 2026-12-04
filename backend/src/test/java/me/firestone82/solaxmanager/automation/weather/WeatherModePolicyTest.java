package me.firestone82.solaxmanager.automation.weather;

import me.firestone82.solaxmanager.TestProperties;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WeatherModePolicyTest {

    private final WeatherModeProperties props = TestProperties.weather();
    private final WeatherModeProperties.Check nine = new WeatherModeProperties.Check(9, 10, 14, 35);

    @Test
    void sunnyWithEnoughBatteryMeansFeedIn() {
        assertThat(WeatherModePolicy.forecastCheck(props, nine, Optional.of(1.0), 40, WorkMode.SELF_USE).target())
                .isEqualTo(WorkMode.FEED_IN_PRIORITY);
    }

    @Test
    void sunnyButBatteryLowMeansSelfUse() {
        assertThat(WeatherModePolicy.forecastCheck(props, nine, Optional.of(1.0), 30, WorkMode.FEED_IN_PRIORITY).target())
                .isEqualTo(WorkMode.SELF_USE);
    }

    @Test
    void cloudyMeansSelfUse() {
        assertThat(WeatherModePolicy.forecastCheck(props, nine, Optional.of(3.4), 90, WorkMode.FEED_IN_PRIORITY).target())
                .isEqualTo(WorkMode.SELF_USE);
    }

    @Test
    void forecastCheckLeavesBackupAndManualAlone() {
        assertThat(WeatherModePolicy.forecastCheck(props, nine, Optional.of(1.0), 90, WorkMode.BACKUP).target()).isNull();
        assertThat(WeatherModePolicy.forecastCheck(props, nine, Optional.of(1.0), 90, WorkMode.MANUAL).target()).isNull();
        assertThat(WeatherModePolicy.forecastCheck(props, nine, Optional.empty(), 90, WorkMode.SELF_USE).target()).isNull();
    }

    @Test
    void stormMeansBackup() {
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(10.5), Optional.of(10.0), WorkMode.SELF_USE, false).target())
                .isEqualTo(WorkMode.BACKUP);
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(10.0), Optional.of(10.0), WorkMode.SELF_USE, false).target())
                .isNull();
    }

    @Test
    void backupIsLeftOnlyWhenOursAndCalm() {
        // ours, next hour calm -> back to self use
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(9.0), Optional.of(8.0), WorkMode.BACKUP, true).target())
                .isEqualTo(WorkMode.SELF_USE);
        // ours, next hour not yet under the clear threshold (hysteresis) -> kept, extended
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(9.0), Optional.of(8.6), WorkMode.BACKUP, true).target())
                .isEqualTo(WorkMode.BACKUP);
        // ours and the storm still on -> kept, extended
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(11.0), Optional.of(11.0), WorkMode.BACKUP, true).target())
                .isEqualTo(WorkMode.BACKUP);
        // set by hand and stormy -> left alone
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(11.0), Optional.of(11.0), WorkMode.BACKUP, false).target())
                .isNull();
        // set by hand -> never touched
        assertThat(WeatherModePolicy.stormCheck(props, Optional.of(1.0), Optional.of(1.0), WorkMode.BACKUP, false).target())
                .isNull();
    }
}
