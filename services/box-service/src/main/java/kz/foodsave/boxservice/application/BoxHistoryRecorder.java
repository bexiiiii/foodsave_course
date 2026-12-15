package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxChangeHistory;
import kz.foodsave.boxservice.domain.BoxChangeHistoryRepository;
import kz.foodsave.boxservice.domain.BoxStatus;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Пишет историю изменений цены/количества/статуса бокса (Box Detail → «История изменений»).
 * Кто внёс — берётся из JWT (currentKeycloakId), если контекст есть.
 */
@Component
public class BoxHistoryRecorder {

    private final BoxChangeHistoryRepository history;

    public BoxHistoryRecorder(BoxChangeHistoryRepository history) {
        this.history = history;
    }

    private UUID actor() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
    }

    public void priceChanged(Box box, BigDecimal oldPrice, BigDecimal newPrice) {
        if (oldPrice == null ? newPrice == null : oldPrice.compareTo(newPrice) == 0) return;
        history.save(new BoxChangeHistory(box.getId(), box.getPartnerId(), "PRICE",
                str(oldPrice), str(newPrice), actor()));
    }

    public void quantityChanged(Box box, int oldQty, int newQty) {
        quantityChanged(box, oldQty, newQty, null);
    }

    public void quantityChanged(Box box, int oldQty, int newQty, String reason) {
        if (oldQty == newQty) return;
        history.save(new BoxChangeHistory(box.getId(), box.getPartnerId(), "QUANTITY",
                String.valueOf(oldQty), String.valueOf(newQty), actor(), reason));
    }

    public void statusChanged(Box box, BoxStatus oldStatus, BoxStatus newStatus) {
        statusChanged(box, oldStatus, newStatus, null);
    }

    public void statusChanged(Box box, BoxStatus oldStatus, BoxStatus newStatus, String reason) {
        if (oldStatus == newStatus) return;
        history.save(new BoxChangeHistory(box.getId(), box.getPartnerId(), "STATUS",
                oldStatus == null ? null : oldStatus.name(),
                newStatus == null ? null : newStatus.name(), actor(), reason));
    }

    private static String str(BigDecimal v) { return v == null ? null : v.toPlainString(); }
}
