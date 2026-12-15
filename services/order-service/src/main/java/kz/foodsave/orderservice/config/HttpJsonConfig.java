package kz.foodsave.orderservice.config;

import kz.foodsave.shared.security.web.AlmatyInstantJson;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JacksonModule;

/** Время в HTTP-ответах — по Астане без зоны, см. {@link AlmatyInstantJson}. */
@Configuration
public class HttpJsonConfig {

    @Bean
    public JacksonModule almatyInstantJson() {
        return AlmatyInstantJson.module();
    }
}
