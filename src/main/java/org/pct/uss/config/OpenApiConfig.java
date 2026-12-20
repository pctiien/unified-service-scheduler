package org.pct.uss.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI ussOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("Unified Service Scheduler API")
                .version("v1")
                .description("Keyloop Scenario A — booking, availability and appointment records."));
    }
}
