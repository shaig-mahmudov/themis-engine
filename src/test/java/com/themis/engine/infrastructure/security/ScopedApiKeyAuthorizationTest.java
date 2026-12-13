package com.themis.engine.infrastructure.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "themis.api-key=admin-full-key",
    "themis.api-keys=reader-1:reader-secret:READ;writer-1:writer-secret:READ,WRITE;metrics-1:metrics-secret:METRICS"
})
@AutoConfigureMockMvc
class ScopedApiKeyAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void enforcesReadWriteAndMetricsScopesAndAllowsSimultaneousKeyRotation() throws Exception {
        // METRICS-only key can scrape /actuator/prometheus but gets 403 on /api/**
        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "metrics-secret"))
            .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/characters")
                .header("X-API-KEY", "metrics-secret"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(jsonPath("$.error").value("Forbidden"));

        // READ-only key can read /api/v1/characters, cannot mutate POST or scrape prometheus
        mockMvc.perform(get("/api/v1/characters")
                .header("X-API-KEY", "reader-secret"))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "reader-secret")
                .contentType("application/json")
                .content("{\"name\":\"Blocked\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403));

        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "reader-secret"))
            .andExpect(status().isForbidden());

        // READ,WRITE key can create/read gameplay endpoints, cannot scrape prometheus
        mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "writer-secret")
                .contentType("application/json")
                .content("{\"name\":\"Allowed\"}"))
            .andExpect(status().isCreated());

        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "writer-secret"))
            .andExpect(status().isForbidden());

        // Primary key continues working during zero-downtime key rotation
        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "admin-full-key"))
            .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/characters")
                .header("X-API-KEY", "admin-full-key"))
            .andExpect(status().isOk());
    }
}
