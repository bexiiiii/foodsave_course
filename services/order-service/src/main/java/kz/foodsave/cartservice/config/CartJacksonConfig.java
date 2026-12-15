package kz.foodsave.cartservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Корзина хранит {@link kz.foodsave.cartservice.domain.Cart} в Redis как JSON.
 * Нужен ObjectMapper с поддержкой Instant (JavaTimeModule).
 *
 * <p>Не {@code @Primary}: корзина живёт в order-service, и общий ObjectMapper там
 * нужен заказам и событиям RabbitMQ в прежнем виде. Берётся по имени {@link #NAME}.</p>
 */
@Configuration
public class CartJacksonConfig {

    public static final String NAME = "cartObjectMapper";

    @Bean(NAME)
    public ObjectMapper cartObjectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}
