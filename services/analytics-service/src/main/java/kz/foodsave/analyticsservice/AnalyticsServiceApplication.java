package kz.foodsave.analyticsservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.analyticsservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.analyticsservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(
        basePackages = {
                "kz.foodsave.analyticsservice.domain",
                "kz.foodsave.shared.domain.audit"
        },
        considerNestedRepositories = true
)
public class AnalyticsServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AnalyticsServiceApplication.class, args);
    }
}
