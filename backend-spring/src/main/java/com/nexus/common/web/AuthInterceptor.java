package com.nexus.common.web;

import com.nexus.common.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Authentication and role checks without Spring Security.
 *
 * <ol>
 *   <li>Endpoints marked {@link PublicEndpoint} pass through.</li>
 *   <li>Otherwise a {@code Authorization: Bearer <token>} header is required (401).</li>
 *   <li>The token is resolved to an {@link AuthenticatedUser}, stored as a request attribute.</li>
 *   <li>{@link RequireRole} on the method (or else the class) is enforced (403).</li>
 * </ol>
 * Errors are thrown as {@link ApiException} and rendered as {@code {"message": ...}}.
 */
public class AuthInterceptor implements HandlerInterceptor {

    public static final String CURRENT_USER_ATTRIBUTE = AuthInterceptor.class.getName() + ".currentUser";
    static final String MISSING_TOKEN = "No token, access denied";
    static final String FORBIDDEN = "Access denied";

    private static final String BEARER_PREFIX = "bearer ";

    private final RequestAuthenticator authenticator;

    public AuthInterceptor(RequestAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true; // CORS pre-flight, static resources
        }
        if (isPublic(method)) {
            return true;
        }

        String token = bearerToken(request);
        if (token == null) {
            throw ApiException.unauthorized(MISSING_TOKEN);
        }
        AuthenticatedUser user = authenticator.authenticate(token);
        request.setAttribute(CURRENT_USER_ATTRIBUTE, user);

        RequireRole required = requiredRole(method);
        if (required != null && Arrays.stream(required.value()).noneMatch(user::hasRole)) {
            throw ApiException.forbidden(FORBIDDEN);
        }
        return true;
    }

    private static boolean isPublic(HandlerMethod method) {
        return method.hasMethodAnnotation(PublicEndpoint.class)
                || AnnotatedElementUtils.hasAnnotation(method.getBeanType(), PublicEndpoint.class);
    }

    private static RequireRole requiredRole(HandlerMethod method) {
        RequireRole onMethod = method.getMethodAnnotation(RequireRole.class);
        return onMethod != null ? onMethod
                : AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), RequireRole.class);
    }

    static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null) {
            return null;
        }
        String trimmed = header.trim();
        if (trimmed.length() <= BEARER_PREFIX.length()
                || !trimmed.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = trimmed.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
