package kz.foodsave.paymentservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.paymentservice",
        // Комиссии (бывший commission-service): те же /api/v1/admin/commissions/** и CommissionService gRPC.
        "kz.foodsave.commissionservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.paymentservice.domain",
        "kz.foodsave.commissionservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(
        basePackages = {
                "kz.foodsave.paymentservice.domain",
                "kz.foodsave.commissionservice.domain",
                "kz.foodsave.shared.domain.audit"
        },
        considerNestedRepositories = true
)
public class PaymentServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }
}
