package kz.foodsave.loyaltyservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.loyaltyservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.loyaltyservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(
        basePackages = {
                "kz.foodsave.loyaltyservice.domain",
                "kz.foodsave.shared.domain.audit"
        },
        considerNestedRepositories = true
)
public class LoyaltyServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(LoyaltyServiceApplication.class, args);
    }
}
