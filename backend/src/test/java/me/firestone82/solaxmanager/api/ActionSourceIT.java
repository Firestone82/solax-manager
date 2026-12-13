package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.activity.ActionEntry;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ClientSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A dashboard action is logged with the device it came from. */
@AutoConfigureMockMvc
class ActionSourceIT extends IntegrationTestBase {

    private static final String PHONE = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";

    @Autowired
    MockMvc mvc;

    @Autowired
    ActionLog actions;

    @Autowired
    Clock clock;

    private List<ActionEntry> since(Instant from) {
        return actions.between(from, from.plus(Duration.ofDays(1)), true, 100);
    }

    @Test
    void anActionCarriesTheDeviceItCameFrom() throws Exception {
        Instant from = clock.instant().minusMillis(1);
        mvc.perform(post("/api/modules/weather/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")
                        .header("X-Device-Name", URLEncoder.encode("Pavlův telefon", StandardCharsets.UTF_8).replace("+", "%20"))
                        .header("User-Agent", PHONE)
                        .with(request -> {
                            request.setRemoteAddr("192.168.0.42");
                            return request;
                        }))
                .andExpect(status().isOk());
        mvc.perform(post("/api/modules/weather/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());

        List<ClientSource> sources = since(from).stream().map(ActionEntry::source).toList();
        assertThat(sources).contains(new ClientSource("Pavlův telefon", "Android · Chrome", "192.168.0.42"));
        // without a name, the browser and the address are still there
        assertThat(sources).anySatisfy(source -> {
            assertThat(source.name()).isNull();
            assertThat(source.address()).isNotNull();
        });

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/actions"))
                .andExpect(jsonPath("$[0].source.address").exists());
    }

    @Test
    void anOperationRunInTheBackgroundKeepsTheDevice() throws Exception {
        Instant now = clock.instant();
        simulator.setSoc(80);
        mvc.perform(post("/api/selling/arm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"start\":\"" + now.plus(Duration.ofHours(2)) + "\",\"end\":\"" + now.plus(Duration.ofHours(3)) + "\"}")
                        .header("X-Device-Name", "PC"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/selling/arm").header("X-Device-Name", "PC")).andExpect(status().isAccepted());

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(since(now.minusMillis(1)))
                .filteredOn(entry -> entry.title().equals("Prodej zrušen"))
                .singleElement()
                .satisfies(entry -> assertThat(entry.source().name()).isEqualTo("PC")));
        // the automation's own entries have no device
        assertThat(ClientSource.current()).isEmpty();
    }
}
