package com.nexus.document;

import com.nexus.ai.OpenRouterProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({DocumentProperties.class, OpenRouterProperties.class})
public class DocumentConfig {
}
