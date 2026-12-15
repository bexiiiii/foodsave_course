package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.ClientEventRepository;
import kz.foodsave.analyticsservice.domain.OrderFactRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Release guardrail for product analytics. It reports missing required context
 * instead of quietly allowing a dashboard to look complete while being wrong.
 */
@Service
public class DataQualityService {

    public record Snapshot(Instant from,
                           long acceptedEvents,
                           long missingPlatform,
                           long missingSession,
                           long missingSchemaVersion,
                           long missingIdentity,
                           long conversionEventsMissingCheckoutId,
                           long fulfilledEvidence,
                           long strictCompleted,
                           long serverFulfilmentEvents,
                           boolean readyForRollout) {}

    private final ClientEventRepository events;
    private final OrderFactRepository orders;

    public DataQualityService(ClientEventRepository events, OrderFactRepository orders) {
        this.events = events;
        this.orders = orders;
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(int days) {
        Instant from = Instant.now().minus(Math.max(1, Math.min(days, 365)), ChronoUnit.DAYS);
        long accepted = events.countByOccurredAtGreaterThanEqual(from);
        long missingPlatform = events.countMissingPlatform(from);
        long missingSession = events.countMissingSession(from);
        long missingSchema = events.countMissingSchemaVersion(from);
        long missingIdentity = events.countMissingIdentity(from);
        long missingCheckout = events.countConversionEventsMissingCheckoutId(from);
        long fulfilled = orders.fulfilledEvidenceCount(from);
        long strictCompleted = orders.strictCompletedCount(from);
        long completedDuringWindow = orders.completedSince(from);
        long serverFulfilled = events.countServerFulfilmentEvents(from);
        boolean ready = accepted > 0 && missingPlatform == 0 && missingSession == 0
                && missingSchema == 0 && missingIdentity == 0 && missingCheckout == 0
                && fulfilled == strictCompleted && serverFulfilled >= completedDuringWindow;
        return new Snapshot(
                from,
                accepted, missingPlatform, missingSession, missingSchema, missingIdentity,
                missingCheckout, fulfilled, strictCompleted, serverFulfilled, ready);
    }
}
