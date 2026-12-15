package kz.foodsave.shared.domain.event.partner;

/**
 * Marketplace visibility decision produced from two completed SLA windows.
 * Consumers must only reduce promotional exposure: direct links and already
 * confirmed orders must remain available to customers.
 */
public record PartnerExposureChangedEvent(String partnerId, boolean restrictExposure) {}
