package me.firestone82.solaxmanager.stats;

import me.firestone82.solaxmanager.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Odd behaviour of the battery, from the recorded samples to the dashboard. */
@AutoConfigureMockMvc
class AnomalyIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    Clock clock;

    @Autowired
    AnomalyService anomalies;

    @BeforeEach
    void noSamples() {
        jdbc.sql("DELETE FROM inverter_sample").update();
        jdbc.sql("DELETE FROM anomaly").update();
        jdbc.sql("DELETE FROM battery_day").update();
    }

    /**
     * Half an hour of charging at 3 kW, a minute apart, the SOC following the energy - until the
     * BMS puts it 9 points up at once after 20 minutes.
     */
    void chargeWithAJump(Instant start) {
        double soc = 50;
        for (int m = 0; m <= 30; m++) {
            if (m == 20) {
                soc += 9;
            }
            jdbc.sql("""
                            INSERT INTO inverter_sample (ts, source, battery_soc, battery_power, battery_temperature, grid_power,
                                work_mode, remote_control, metered_grid)
                            VALUES (?, 'MODBUS', ?, 3000, 25, 0, 'SELF_USE', 0, 1)""")
                    .params(start.plus(Duration.ofMinutes(m)).toEpochMilli(), (int) Math.floor(soc))
                    .update();
            soc += 3000.0 / 60 / 1000 / 11.6 * 100;
        }
    }

    @Test
    void aPastDayIsCheckedOnceAndShownWithItsCapacity() throws Exception {
        LocalDate day = LocalDate.now(clock).minusDays(3);
        chargeWithAJump(day.atTime(10, 0).atZone(clock.getZone()).toInstant());

        // the day itself and the two empty ones after it
        assertThat(anomalies.checkPastDays(AnomalyService.DAYS_PER_RUN)).isEqualTo(3);
        assertThat(anomalies.checkPastDays(AnomalyService.DAYS_PER_RUN)).isZero();

        mvc.perform(get("/api/stats/daily").param("from", day.toString()).param("to", day.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksEnabled").value(true))
                .andExpect(jsonPath("$.batteryCapacity").value(11.6))
                .andExpect(jsonPath("$.anomalies.length()").value(1))
                .andExpect(jsonPath("$.anomalies[0].kind").value("SOC_JUMP"))
                .andExpect(jsonPath("$.anomalies[0].severity").value("INFO"))
                .andExpect(jsonPath("$.anomalies[0].day").value(day.toString()))
                .andExpect(jsonPath("$.anomalies[0].title").value("Nabití baterie poskočilo nahoru"))
                .andExpect(jsonPath("$.battery[0].day").value(day.toString()))
                // 1.5 kWh moved the SOC 21 points, the jump included
                .andExpect(jsonPath("$.battery[0].chargeCapacity").isNumber());

        mvc.perform(get("/api/stats/day").param("day", day.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.samples.length()").value(31))
                .andExpect(jsonPath("$.anomalies[0].day").value(day.toString()));
        mvc.perform(get("/api/stats/day").param("day", day.plusDays(1).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anomalies").isEmpty());
    }

    @Test
    void dailyAlertsGroupOnlyFailuresWithinTheSelectedLocalDays() throws Exception {
        LocalDate day = LocalDate.now(clock).minusDays(10);
        Instant start = day.atStartOfDay(clock.getZone()).toInstant();
        Instant nextDay = day.plusDays(1).atStartOfDay(clock.getZone()).toInstant();
        action(start.minusMillis(1), "modbus", "Modbus neodpovídá", "Před obdobím", false);
        action(start, "modbus", "Modbus neodpovídá", "První chyba", false);
        action(start.plusSeconds(5), "modbus", "Modbus neodpovídá", "Poslední chyba", false);
        action(start.plusSeconds(10), "charging", "Zahájení nákupu selhalo", "Střídač neodpovídá", false);
        action(start.plusSeconds(15), "charging", "Nákup dokončen", null, true);
        action(nextDay, "modbus", "Modbus neodpovídá", "Další den", false);

        mvc.perform(get("/api/stats/daily").param("from", day.toString()).param("to", day.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failures.length()").value(2))
                .andExpect(jsonPath("$.failures[0].module").value("charging"))
                .andExpect(jsonPath("$.failures[1].module").value("modbus"))
                .andExpect(jsonPath("$.failures[1].detail").value("Poslední chyba"))
                .andExpect(jsonPath("$.failures[1].count").value(2));
    }

    private void action(Instant at, String module, String title, String detail, boolean success) {
        jdbc.sql("""
                        INSERT INTO action_log (ts, module, type, title, detail, success, changed)
                        VALUES (?, ?, 'ERROR', ?, ?, ?, 1)""")
                .params(at.toEpochMilli(), module, title, detail, success ? 1 : 0)
                .update();
    }

    @Test
    void anOlderBackLogIsCaughtUpWithAFewDaysAtATime() {
        chargeWithAJump(LocalDate.now(clock).minusDays(10).atTime(10, 0).atZone(clock.getZone()).toInstant());

        assertThat(anomalies.checkPastDays(4)).isEqualTo(4);
        assertThat(anomalies.checkPastDays(4)).isEqualTo(4);
        assertThat(anomalies.checkPastDays(4)).isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM anomaly").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void todayIsCheckedLiveAndCountedOnTheOverview() throws Exception {
        Instant start = clock.instant().minus(Duration.ofMinutes(40));
        assumeThat(start.atZone(clock.getZone()).toLocalDate()).isEqualTo(LocalDate.now(clock));
        chargeWithAJump(start);

        mvc.perform(get("/api/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anomalies[*].kind", hasItem("SOC_JUMP")));
        mvc.perform(get("/api/stats/daily"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anomalies[*].kind", hasItem("SOC_JUMP")));
        // today is never stored - it is not over
        assertThat(jdbc.sql("SELECT COUNT(*) FROM anomaly").query(Long.class).single()).isZero();
    }
}
