package kz.foodsave.partnerservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@ComponentScan(basePackages = {
        "kz.foodsave.partnerservice",
        // Меню (бывший menu-service): те же /api/v1/menu/**, MenuService gRPC и очереди POS.
        "kz.foodsave.menuservice",
        // Отзывы (бывший review-service): те же /api/v1/reviews/**, /find-videos/** и ReviewService gRPC.
        "kz.foodsave.reviewservice",
        // Гео (бывший geo-service): те же /api/v1/geo/**, /api/v1/admin/geo/** и GeoService gRPC.
        "kz.foodsave.geoservice",
        "kz.foodsave.shared"
})
@EntityScan(basePackages = {
        "kz.foodsave.partnerservice.domain",
        "kz.foodsave.menuservice.domain",
        "kz.foodsave.reviewservice.domain",
        "kz.foodsave.geoservice.domain",
        "kz.foodsave.shared.domain.audit",
        "kz.foodsave.shared.messaging.outbox"
})
@EnableJpaRepositories(
        basePackages = {
                "kz.foodsave.partnerservice.domain",
                "kz.foodsave.menuservice.domain",
                "kz.foodsave.reviewservice.domain",
                "kz.foodsave.geoservice.domain",
                "kz.foodsave.shared.domain.audit"
        },
        considerNestedRepositories = true
)
public class PartnerServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(PartnerServiceApplication.class, args);
    }
}
