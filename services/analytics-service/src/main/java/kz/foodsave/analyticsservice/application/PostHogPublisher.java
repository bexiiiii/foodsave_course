package kz.foodsave.analyticsservice.application;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mirrors verified server facts to PostHog without becoming part of a customer
 * request or RabbitMQ acknowledgement path. The internal analytics database
 * remains the durable source of truth if PostHog is unavailable.
 */
@Component
public class PostHogPublisher {

    private static final Logger log = LoggerFactory.getLogger(PostHogPublisher.class);

    private final String projectToken;
    private final RestClient http;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public PostHogPublisher(
            @Value("${foodsave.posthog.project-token:}") String projectToken,
            @Value("${foodsave.posthog.host:https://us.i.posthog.com}") String host) {
        this.projectToken = projectToken == null ? "" : projectToken.trim();
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder()
                .baseUrl((host == null || host.isBlank() ? "https://us.i.posthog.com" : host)
                        .replaceAll("/+$", ""))
                .requestFactory(factory)
                .build();
    }

    public void capture(String event, UUID distinctId, Map<String, ?> eventProperties) {
        if (projectToken.isBlank() || distinctId == null) return;

        var properties = new LinkedHashMap<String, Object>();
        properties.put("distinct_id", distinctId.toString());
        properties.put("$insert_id", UUID.nameUUIDFromBytes(
                (event + ":" + distinctId + ":" + eventProperties.get("order_id")).getBytes()
        ).toString());
        properties.put("source", "server");
        eventProperties.forEach((key, value) -> {
            if (value != null) properties.put(key, value);
        });

        try {
            executor.submit(() -> {
                try {
                    http.post()
                            .uri("/batch/")
                            .body(Map.of(
                                    "api_key", projectToken,
                                    "batch", java.util.List.of(Map.of(
                                            "event", event,
                                            "properties", properties
                                    ))
                            ))
                            .retrieve()
                            .toBodilessEntity();
                } catch (RestClientException e) {
                    log.debug("posthog {} delivery failed: {}", event, e.getMessage());
                } catch (Exception e) {
                    log.debug("posthog {} delivery failed", event, e);
                }
            });
        } catch (RuntimeException e) {
            // Analytics must never affect order processing or message acknowledgement.
            log.debug("posthog {} enqueue failed: {}", event, e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdown();
    }
}
