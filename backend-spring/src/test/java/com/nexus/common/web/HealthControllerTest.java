package com.nexus.common.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Web-layer test of the health endpoint with the database check mocked
 * (runs without PostgreSQL). MockMvc paths exclude the /api context path.
 */
@WebMvcTest(HealthController.class)
class HealthControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DatabaseHealthService databaseHealthService;

    @MockitoBean
    private com.nexus.common.web.RequestAuthenticator requestAuthenticator;

    @Test
    void returns200WhenDatabaseIsUp() throws Exception {
        when(databaseHealthService.isDatabaseUp()).thenReturn(true);

        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value("UP"))
                .andExpect(jsonPath("$.service").value("nexus-backend"))
                .andExpect(jsonPath("$.timestamp").isString());
    }

    @Test
    void returns503WhenDatabaseIsDown() throws Exception {
        when(databaseHealthService.isDatabaseUp()).thenReturn(false);

        mvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.database").value("DOWN"));
    }
}
