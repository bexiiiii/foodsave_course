package kz.foodsave.notificationservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.notificationservice",
        // Реклама и сторис (бывший advertising-service): те же /api/v1/stories/**, /api/v1/ads/** и AdvertisingService gRPC.
        "kz.foodsave.advertisingservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.notificationservice.domain",
        "kz.foodsave.advertisingservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(
        basePackages = {
                "kz.foodsave.notificationservice.domain",
                "kz.foodsave.advertisingservice.domain",
                "kz.foodsave.shared.domain.audit"
        },
        considerNestedRepositories = true
)
public class NotificationServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
