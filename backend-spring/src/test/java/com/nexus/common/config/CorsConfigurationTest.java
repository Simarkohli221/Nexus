package com.nexus.common.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nexus.common.web.DatabaseHealthService;
import com.nexus.common.web.HealthController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = HealthController.class,
        properties = "nexus.cors.allowed-origins=http://localhost:5173,https://nexus.example.edu")
class CorsConfigurationTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DatabaseHealthService databaseHealthService;

    @MockitoBean
    private com.nexus.common.web.RequestAuthenticator requestAuthenticator;

    @Test
    void allowsConfiguredOrigin() throws Exception {
        mvc.perform(options("/health")
                        .header(HttpHeaders.ORIGIN, "https://nexus.example.edu")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://nexus.example.edu"));
    }

    @Test
    void rejectsUnknownOrigin() throws Exception {
        mvc.perform(options("/health")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
