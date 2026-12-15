package kz.foodsave.notificationservice.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Включает @Scheduled для BroadcastDispatcher. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
