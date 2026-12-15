package kz.foodsave.boxservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.boxservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.boxservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(basePackages = {
        "kz.foodsave.boxservice.domain",
        "kz.foodsave.shared.domain.audit"
})
public class BoxServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(BoxServiceApplication.class, args);
    }
}
