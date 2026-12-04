package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Going back in time: the overview rebuilt from what was recorded. */
@AutoConfigureMockMvc
class HistoryIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    Clock clock;

    @Test
    void theOverviewOfAPastMomentComesFromTheRecords() throws Exception {
        Instant then = clock.instant().minus(Duration.ofDays(3)).truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        jdbc.sql("DELETE FROM inverter_sample").update();
        jdbc.sql("""
                        INSERT INTO inverter_sample (ts, source, battery_soc, battery_power, pv_power, grid_power, load_power,
                            work_mode, export_limit, metered_grid)
                        VALUES (?, 'MODBUS', 73, 1200, 4800, 2900, 700, 'SELF_USE', 3950, 0)""")
                .param(then.minus(Duration.ofMinutes(1)).toEpochMilli()).update();
        jdbc.sql("INSERT INTO mode_change (ts, from_mode, to_mode, origin) VALUES (?, 'SELF_USE', 'FEED_IN_PRIORITY', 'battery')")
                .param(then.minus(Duration.ofHours(2)).toEpochMilli()).update();
        jdbc.sql("""
                        INSERT INTO remote_session (kind, transport, origin, started_at, ends_at, power, state, ended_at, mode, managed)
                        VALUES ('MODE_WINDOW', 'CLOUD', 'weather', ?, ?, 0, 'ENDED', ?, 'BACKUP', 0)""")
                .params(then.minus(Duration.ofMinutes(30)).toEpochMilli(), then.plus(Duration.ofMinutes(30)).toEpochMilli(),
                        then.plus(Duration.ofMinutes(30)).toEpochMilli())
                .update();

        mvc.perform(get("/api/overview").param("at", then.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history").value(true))
                .andExpect(jsonPath("$.inverter.snapshot.batterySoc").value(73))
                .andExpect(jsonPath("$.inverter.snapshot.pvPower").value(4800.0))
                .andExpect(jsonPath("$.mode.persistent").value("FEED_IN_PRIORITY"))
                .andExpect(jsonPath("$.mode.effective").value("BACKUP"))
                .andExpect(jsonPath("$.supply").value("LOW"));
    }

    @Test
    void aPastDayShowsHowItEnded() throws Exception {
        java.time.LocalDate day = java.time.LocalDate.now(clock).minusDays(5);
        Instant morning = day.atTime(8, 0).atZone(clock.getZone()).toInstant();
        Instant evening = day.atTime(21, 30).atZone(clock.getZone()).toInstant();
        Instant nextDay = day.plusDays(1).atTime(0, 30).atZone(clock.getZone()).toInstant();
        jdbc.sql("DELETE FROM inverter_sample").update();
        for (Object[] row : new Object[][]{{morning, 40}, {evening, 81}, {nextDay, 12}}) {
            jdbc.sql("INSERT INTO inverter_sample (ts, source, battery_soc, work_mode) VALUES (?, 'MODBUS', ?, 'SELF_USE')")
                    .params(((Instant) row[0]).toEpochMilli(), row[1]).update();
        }

        mvc.perform(get("/api/overview").param("day", day.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history").value(true))
                .andExpect(jsonPath("$.inverter.snapshot.batterySoc").value(81));
    }

    @Test
    void withoutAMomentTheOverviewIsLive() throws Exception {
        mvc.perform(get("/api/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history").value(false));
        mvc.perform(get("/api/charging")).andExpect(status().isOk()).andExpect(jsonPath("$.plans").isArray());
        mvc.perform(get("/api/selling").param("day", "2026-01-15")).andExpect(status().isOk());
    }
}
