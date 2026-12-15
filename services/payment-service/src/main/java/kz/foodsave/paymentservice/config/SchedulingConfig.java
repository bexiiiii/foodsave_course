package kz.foodsave.paymentservice.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Нужен для опроса платежей, по которым не пришёл вебхук. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
