package kz.foodsave.supportservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.supportservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.supportservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(
        basePackages = {
                "kz.foodsave.supportservice.domain",
                "kz.foodsave.shared.domain.audit"
        },
        considerNestedRepositories = true
)
public class SupportServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(SupportServiceApplication.class, args);
    }
}
