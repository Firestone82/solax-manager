package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class ApiIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void readEndpointsAnswer() throws Exception {
        mvc.perform(get("/api/config")).andExpect(status().isOk()).andExpect(jsonPath("$.allowControl").value(true));
        mvc.perform(get("/api/overview")).andExpect(status().isOk()).andExpect(jsonPath("$.inverter.snapshot.batterySoc").exists());
        mvc.perform(get("/api/prices")).andExpect(status().isOk());
        mvc.perform(get("/api/weather")).andExpect(status().isOk());
        mvc.perform(get("/api/timeline")).andExpect(status().isOk());
        mvc.perform(get("/api/actions")).andExpect(status().isOk());
        mvc.perform(get("/api/plan")).andExpect(status().isOk()).andExpect(jsonPath("$.planned").isArray());
        mvc.perform(get("/api/modules")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(4));
        mvc.perform(get("/api/stats/daily")).andExpect(status().isOk());
        mvc.perform(get("/api/selling")).andExpect(status().isOk());
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        mvc.perform(post("/api/control/work-mode").contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"MANUAL\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/control/charge").contentType(MediaType.APPLICATION_JSON).content("{\"power\":5000}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/modules/nope/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void modulesCanBeToggled() throws Exception {
        mvc.perform(post("/api/modules/weather/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(post("/api/modules/weather/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
    }
}
