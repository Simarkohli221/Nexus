package com.nexus.common.exception;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = GlobalExceptionHandlerTest.ThrowingController.class)
@Import(GlobalExceptionHandlerTest.ThrowingController.class)
class GlobalExceptionHandlerTest {

    record NameRequest(@NotBlank String name) {
    }

    @com.nexus.common.web.PublicEndpoint
    @RestController
    static class ThrowingController {

        @GetMapping("/test/not-found")
        String notFound() {
            throw ApiException.notFound("Application not found");
        }

        @GetMapping("/test/with-details")
        String withDetails() {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "Clear pending dues before approval",
                    java.util.Map.of("dues", java.util.Map.of("libraryDue", 50)));
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException("secret internal detail");
        }

        @PostMapping("/test/validated")
        String validated(@Valid @RequestBody NameRequest request) {
            return request.name();
        }

        @GetMapping("/test/number/{value}")
        String number(@PathVariable int value) {
            return String.valueOf(value);
        }
    }

    @Autowired
    private MockMvc mvc;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.nexus.common.web.RequestAuthenticator requestAuthenticator;

    @Test
    void apiExceptionKeepsStatusAndMessage() throws Exception {
        mvc.perform(get("/test/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Application not found"));
    }

    @Test
    void apiExceptionDetailsAreAddedNextToMessage() throws Exception {
        mvc.perform(get("/test/with-details"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Clear pending dues before approval"))
                .andExpect(jsonPath("$.dues.libraryDue").value(50));
    }

    @Test
    void unexpectedErrorsHideInternalDetails() throws Exception {
        mvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Server error"));
    }

    @Test
    void validationErrorsReturn400WithFieldMessage() throws Exception {
        mvc.perform(post("/test/validated").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("name must not be blank"));
    }

    @Test
    void malformedJsonReturns400() throws Exception {
        mvc.perform(post("/test/validated").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body"));
    }

    @Test
    void typeMismatchReturns400() throws Exception {
        mvc.perform(get("/test/number/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for value"));
    }

    @Test
    void wrongMethodReturns405() throws Exception {
        mvc.perform(post("/test/not-found"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.message").value("Method not allowed"));
    }

    @Test
    void unknownPathReturns404Message() throws Exception {
        mvc.perform(get("/test/nothing-here"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Not found"));
    }
}
