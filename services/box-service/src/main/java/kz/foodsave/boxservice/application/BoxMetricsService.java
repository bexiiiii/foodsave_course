package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxMetrics;
import kz.foodsave.boxservice.domain.BoxMetricsRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@Transactional
public class BoxMetricsService {

    private final BoxMetricsRepository metrics;
    private final BoxService boxes;

    public BoxMetricsService(BoxMetricsRepository metrics, BoxService boxes) {
        this.metrics = metrics;
        this.boxes = boxes;
    }

    public void recordView(UUID boxId) {
        upsert(boxId).addView();
    }

    public void recordClick(UUID boxId) {
        upsert(boxId).addClick();
    }

    @Transactional(readOnly = true)
    public BoxMetrics get(UUID partnerId, UUID boxId) {
        BoxMetrics m = metrics.findById(boxId).orElse(null);
        if (m == null) {
            // ensure ownership even when no metrics yet
            Box b = boxes.byId(boxId);
            ensureOwner(partnerId, b.getPartnerId());
            return new BoxMetrics(boxId, b.getPartnerId());
        }
        ensureOwner(partnerId, m.getPartnerId());
        return m;
    }

    private BoxMetrics upsert(UUID boxId) {
        return metrics.findById(boxId).orElseGet(() -> {
            Box b = boxes.byId(boxId);
            return metrics.save(new BoxMetrics(boxId, b.getPartnerId()));
        });
    }

    private void ensureOwner(UUID actorPartner, UUID ownerPartner) {
        if (!ownerPartner.equals(actorPartner)) {
            throw new FoodSaveException("FORBIDDEN", "Box belongs to another partner");
        }
    }
}
