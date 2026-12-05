package me.firestone82.solaxmanager.api;

import com.jayway.jsonpath.JsonPath;
import me.firestone82.solaxmanager.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An action started from the dashboard can be followed step by step until it ends. */
@AutoConfigureMockMvc
class OperationIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void aModeChangeReportsItsSteps() throws Exception {
        String id = started(post("/api/control/work-mode").contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"BACKUP\"}"));

        String finished = awaitEnd(id);
        assertThat(JsonPath.<String>read(finished, "$.state")).isEqualTo("DONE");
        List<String> steps = JsonPath.read(finished, "$.steps[*].text");
        assertThat(steps).contains("Čtu aktuální režim ze střídače", "Odesílám příkaz přes SolaX Cloud");
        assertThat(JsonPath.<List<String>>read(finished, "$.steps[*].state")).doesNotContain("RUNNING");
    }

    @Test
    void cancellingNothingStillEnds() throws Exception {
        String id = started(delete("/api/selling/arm"));
        String finished = awaitEnd(id);
        assertThat(JsonPath.<String>read(finished, "$.state")).isEqualTo("DONE");
        assertThat(JsonPath.<String>read(finished, "$.message")).contains("žádný prodej");
    }

    @Test
    void anUnknownOperationIsNotFound() throws Exception {
        mvc.perform(get("/api/operations/nope")).andExpect(status().isNotFound());
    }

    private String started(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        String body = mvc.perform(request).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.operationId");
    }

    private String awaitEnd(String id) {
        String[] last = new String[1];
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            last[0] = mvc.perform(get("/api/operations/" + id)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            return !"RUNNING".equals(JsonPath.read(last[0], "$.state"));
        });
        return last[0];
    }
}
