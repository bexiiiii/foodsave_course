package kz.foodsave.boxservice.application;

import com.redis.testcontainers.RedisContainer;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test: end-to-end атомарной резервации с настоящими Postgres + Redis.
 *
 * Запуск:
 *   ./gradlew :services:box-service:test --tests "*IntegrationTest"
 * Требует Docker.
 *
 * Тег "integration" — позволяет фильтровать в CI:
 *   ./gradlew test -PexcludeTags=integration   (быстрый юнит-проход)
 *   ./gradlew test -PincludeTags=integration   (только integration)
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class BoxServiceReserveIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("foodsave_boxes")
            .withUsername("foodsave")
            .withPassword("foodsave_dev");

    @Container
    static RedisContainer redis = new RedisContainer(DockerImageName.parse("redis:7-alpine"));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        r.add("spring.data.redis.password", () -> "");
        // отключаем outbox poller и actuator stuff
        r.add("foodsave.outbox.enabled", () -> "false");
        r.add("foodsave.grpc.server.enabled", () -> "false");
    }

    @Autowired BoxService service;
    @Autowired BoxRepository boxes;

    @Test
    void parallelReserve_neverOverbooks() throws Exception {
        // 1 бокс с остатком 10
        Box box = new Box(UUID.randomUUID(), "Bag", new BigDecimal("1000"), 10,
                Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200));
        Box saved = boxes.save(box);
        UUID boxId = saved.getId();

        // 30 параллельных попыток зарезервировать по 1 единице → только 10 должны успеть
        int threads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<BoxService.ReserveResult>> futures = new ArrayList<>(threads);
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit((Callable<BoxService.ReserveResult>) () -> {
                start.await();
                return service.reserve(boxId, UUID.randomUUID(), 1);
            }));
        }
        start.countDown();

        int successes = 0;
        for (Future<BoxService.ReserveResult> f : futures) {
            if (f.get().success()) successes++;
        }
        pool.shutdown();

        // Должно быть ровно 10 успешных резерваций, остаток в БД — 0
        assertThat(successes).isEqualTo(10);
        Box reloaded = boxes.findById(boxId).orElseThrow();
        assertThat(reloaded.getQuantityAvailable()).isZero();
    }
}
