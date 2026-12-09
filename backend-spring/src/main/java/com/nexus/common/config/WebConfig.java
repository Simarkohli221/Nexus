package com.nexus.common.config;

import com.nexus.common.web.AuthInterceptor;
import com.nexus.common.web.CurrentUserArgumentResolver;
import com.nexus.common.web.RequestAuthenticator;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC configuration: CORS restricted to the configured frontend origins (the Node
 * backend allowed every origin), the authentication interceptor and {@code @CurrentUser}.
 */
@Configuration
@EnableConfigurationProperties(NexusProperties.class)
public class WebConfig implements WebMvcConfigurer {

    /** Springdoc and the servlet error page; everything else goes through the interceptor. */
    static final String[] UNAUTHENTICATED_PATHS = {
            "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**", "/error"
    };

    private final NexusProperties properties;
    private final RequestAuthenticator requestAuthenticator;

    public WebConfig(NexusProperties properties, RequestAuthenticator requestAuthenticator) {
        this.properties = properties;
        this.requestAuthenticator = requestAuthenticator;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(properties.cors().allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, HttpHeaders.ACCEPT)
                .exposedHeaders(HttpHeaders.CONTENT_DISPOSITION)
                .allowCredentials(false)
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(requestAuthenticator))
                .addPathPatterns("/**")
                .excludePathPatterns(UNAUTHENTICATED_PATHS);
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new CurrentUserArgumentResolver());
    }
}
