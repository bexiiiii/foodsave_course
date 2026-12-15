package kz.foodsave.boxservice.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Включает @Scheduled для BoxScheduleReconciler. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
