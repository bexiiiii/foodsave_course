package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxMetrics;
import kz.foodsave.boxservice.domain.BoxMetricsRepository;
import kz.foodsave.boxservice.grpc.PartnerCategoryClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Дописывает к боксам то, что живёт в partner-service: открыто ли заведение,
 * адрес и точку выдачи, расстояние до покупателя, ссылку «поделиться».
 * На страницу — по одному запросу на заведение, а не на бокс.
 */
@Component
public class BoxEnricher {

    private final PartnerCategoryClient partners;
    private final BoxMetricsRepository metrics;
    private final BoxPresenceService presence;
    private final String webBase;

    public BoxEnricher(PartnerCategoryClient partners,
                       BoxMetricsRepository metrics,
                       BoxPresenceService presence,
                       @Value("${foodsave.share.web-base:https://foodsave.kz}") String webBase) {
        this.partners = partners;
        this.metrics = metrics;
        this.presence = presence;
        this.webBase = webBase.replaceAll("/+$", "");
    }

    public String shareUrl(UUID boxId) {
        return webBase + "/b/" + boxId;
    }

    public List<BoxDtos.BoxResponse> toResponses(Collection<Box> boxes, Double lat, Double lng) {
        return toResponses(boxes, lat, lng, false);
    }

    /** Витрина покупателя: скидка считается из цен, даже если процент у бокса не записан. */
    public List<BoxDtos.BoxResponse> toCustomerResponses(Collection<Box> boxes, Double lat, Double lng) {
        return toResponses(boxes, lat, lng, true);
    }

    private List<BoxDtos.BoxResponse> toResponses(Collection<Box> boxes, Double lat, Double lng, boolean customerView) {
        if (boxes.isEmpty()) return List.of();
        Set<UUID> partnerIds = boxes.stream().map(Box::getPartnerId).collect(Collectors.toSet());
        Map<UUID, PartnerCategoryClient.PartnerInfo> info = partners.infoOf(partnerIds);
        Set<UUID> closed = Set.copyOf(partners.closedPartners(partnerIds));
        Map<UUID, Long> views = metrics.findAllById(boxes.stream().map(Box::getId).toList()).stream()
                .collect(Collectors.toMap(BoxMetrics::getBoxId, BoxMetrics::getViews));
        Map<UUID, Long> viewers = presence.counts(boxes.stream().map(Box::getId).toList());
        return boxes.stream()
                .map(b -> BoxDtos.BoxResponse.from(b, enrichment(b, info.get(b.getPartnerId()),
                        closed.contains(b.getPartnerId()), lat, lng,
                        views.getOrDefault(b.getId(), 0L), viewers.getOrDefault(b.getId(), 0L)),
                        customerView ? b.effectiveDiscountPercent() : b.getDiscountPercent()))
                .toList();
    }

    public BoxDtos.BoxResponse toResponse(Box box, Double lat, Double lng) {
        return toResponses(List.of(box), lat, lng).getFirst();
    }

    private BoxDtos.Enrichment enrichment(Box b, PartnerCategoryClient.PartnerInfo p, boolean closed,
                                          Double lat, Double lng, long viewCount, long viewersNow) {
        BoxDtos.Location location = null;
        Double distance = null;
        if (p != null && p.hasLocation()) {
            String label = p.name() != null ? p.name() : b.getPartnerNameDenorm();
            location = BoxDtos.Location.of(b.getPartnerId(), p.latitude(), p.longitude(), p.address(), label);
            if (lat != null && lng != null) {
                distance = (double) Math.round(haversineMeters(lat, lng, p.latitude(), p.longitude()));
            }
        }
        return new BoxDtos.Enrichment(
                // Не смогли узнать список закрытых — лучше не пугать «закрыто».
                p == null ? null : !closed,
                p == null ? null : p.address(),
                p == null ? null : p.logoUrl(),
                location, distance, shareUrl(b.getId()), viewCount, viewersNow);
    }

    static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }
}
