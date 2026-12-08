package com.nexus.common.web;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.support.ClassLevelRoleTestController;
import com.nexus.support.RoleTestController;
import com.nexus.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Interceptor behaviour with the token check mocked: public endpoints, missing/malformed
 * headers, invalid and expired tokens, role checks (method and class level), @CurrentUser.
 */
@WebMvcTest(controllers = {RoleTestController.class, ClassLevelRoleTestController.class})
@Import({RoleTestController.class, ClassLevelRoleTestController.class})
class AuthInterceptorWebMvcTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RequestAuthenticator authenticator;

    private AuthenticatedUser as(Role role, String token) {
        AuthenticatedUser user = new AuthenticatedUser(ObjectIdGenerator.generate(), "U", "u@x.edu", role);
        when(authenticator.authenticate(token)).thenReturn(user);
        return user;
    }

    @Test
    void publicEndpointNeedsNoToken() throws Exception {
        mvc.perform(get("/test-auth/public")).andExpect(status().isOk()).andExpect(jsonPath("$.access").value("public"));
        verify(authenticator, never()).authenticate(anyString());
    }

    @Test
    void missingTokenIs401WithNodeMessage() throws Exception {
        mvc.perform(get("/test-auth/any"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("No token, access denied"));
    }

    @Test
    void malformedAuthorizationHeaderIs401() throws Exception {
        for (String header : new String[] {"token-without-scheme", "Basic abc", "Bearer", "Bearer   "}) {
            mvc.perform(get("/test-auth/any").header(HttpHeaders.AUTHORIZATION, header))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("No token, access denied"));
        }
        verify(authenticator, never()).authenticate(anyString());
    }

    @Test
    void invalidAndExpiredTokensAre401() throws Exception {
        when(authenticator.authenticate("bad")).thenThrow(ApiException.unauthorized("Invalid token"));
        when(authenticator.authenticate("old")).thenThrow(ApiException.unauthorized("Token expired"));

        mvc.perform(get("/test-auth/any").header(HttpHeaders.AUTHORIZATION, "Bearer bad"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").value("Invalid token"));
        mvc.perform(get("/test-auth/any").header(HttpHeaders.AUTHORIZATION, "Bearer old"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").value("Token expired"));
    }

    @Test
    void currentUserIsInjected() throws Exception {
        AuthenticatedUser user = as(Role.STUDENT, "t1");
        mvc.perform(get("/test-auth/any").header(HttpHeaders.AUTHORIZATION, "bearer t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.id()))
                .andExpect(jsonPath("$.role").value("student"));
    }

    @Test
    void requireRoleOnMethod() throws Exception {
        as(Role.STUDENT, "student");
        as(Role.LAB, "lab");
        as(Role.HOD, "hod");

        mvc.perform(get("/test-auth/lab").header(HttpHeaders.AUTHORIZATION, "Bearer student"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value("Access denied"));
        mvc.perform(get("/test-auth/lab").header(HttpHeaders.AUTHORIZATION, "Bearer hod"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/test-auth/lab").header(HttpHeaders.AUTHORIZATION, "Bearer lab"))
                .andExpect(status().isOk());
        mvc.perform(get("/test-auth/staff").header(HttpHeaders.AUTHORIZATION, "Bearer hod"))
                .andExpect(status().isOk());
        mvc.perform(get("/test-auth/staff").header(HttpHeaders.AUTHORIZATION, "Bearer student"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/test-auth/student").header(HttpHeaders.AUTHORIZATION, "Bearer lab"))
                .andExpect(status().isForbidden());
    }

    @Test
    void requireRoleOnClassAndMethodOverride() throws Exception {
        as(Role.PRINCIPAL, "principal");
        as(Role.HOD, "hod");

        mvc.perform(get("/test-auth/principal-office").header(HttpHeaders.AUTHORIZATION, "Bearer principal"))
                .andExpect(status().isOk());
        mvc.perform(get("/test-auth/principal-office").header(HttpHeaders.AUTHORIZATION, "Bearer hod"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/test-auth/principal-office/shared").header(HttpHeaders.AUTHORIZATION, "Bearer hod"))
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedRequestToRoleEndpointIs401NotForbidden() throws Exception {
        mvc.perform(get("/test-auth/lab")).andExpect(status().isUnauthorized());
    }
}
