package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxTemplate;
import kz.foodsave.boxservice.domain.BoxTemplateRepository;
import kz.foodsave.boxservice.domain.PricingMode;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class BoxTemplateService {

    private final BoxTemplateRepository templates;
    private final BoxService boxes;

    public BoxTemplateService(BoxTemplateRepository templates, BoxService boxes) {
        this.templates = templates;
        this.boxes = boxes;
    }

    public BoxTemplate create(UUID partnerId, String name, String category, String description,
                              String imageUrl, String pickupRules, BigDecimal defaultPrice,
                              BigDecimal defaultDiscountPercent, int defaultQuantity,
                              int defaultPickupDurationMinutes) {
        BoxTemplate t = new BoxTemplate(partnerId, name, category, description, imageUrl, pickupRules,
                defaultPrice, defaultDiscountPercent, defaultQuantity, defaultPickupDurationMinutes);
        return templates.save(t);
    }

    @Transactional(readOnly = true)
    public List<BoxTemplate> list(UUID partnerId, boolean includeArchived) {
        return includeArchived
                ? templates.findByPartnerIdOrderByCreatedAtDesc(partnerId)
                : templates.findByPartnerIdAndArchivedFalseOrderByCreatedAtDesc(partnerId);
    }

    @Transactional(readOnly = true)
    public BoxTemplate get(UUID partnerId, UUID id) {
        return ownedBy(partnerId, id);
    }

    public BoxTemplate update(UUID partnerId, UUID id, String name, String category, String description,
                              String imageUrl, String pickupRules, BigDecimal defaultPrice,
                              BigDecimal defaultDiscountPercent, Integer defaultQuantity,
                              Integer defaultPickupDurationMinutes) {
        BoxTemplate t = ownedBy(partnerId, id);
        if (name != null) t.setName(name);
        if (category != null) t.setCategory(category);
        if (description != null) t.setDescription(description);
        if (imageUrl != null) t.setImageUrl(imageUrl);
        if (pickupRules != null) t.setPickupRules(pickupRules);
        if (defaultPrice != null) t.setDefaultPrice(defaultPrice);
        if (defaultDiscountPercent != null) t.setDefaultDiscountPercent(defaultDiscountPercent);
        if (defaultQuantity != null) t.setDefaultQuantity(defaultQuantity);
        if (defaultPickupDurationMinutes != null) t.setDefaultPickupDurationMinutes(defaultPickupDurationMinutes);
        return t;
    }

    public BoxTemplate setItems(UUID partnerId, UUID id, List<BoxTemplate.Item> items) {
        BoxTemplate t = ownedBy(partnerId, id);
        t.setItems(items);
        return t;
    }

    public void archive(UUID partnerId, UUID id) {
        ownedBy(partnerId, id).archive();
    }

    public BoxTemplate duplicate(UUID partnerId, UUID id) {
        BoxTemplate s = ownedBy(partnerId, id);
        BoxTemplate copy = new BoxTemplate(partnerId, s.getName() + " (copy)", s.getCategory(),
                s.getDescription(), s.getImageUrl(), s.getPickupRules(), s.getDefaultPrice(),
                s.getDefaultDiscountPercent(), s.getDefaultQuantity(), s.getDefaultPickupDurationMinutes());
        copy.setItems(s.getItems());
        return templates.save(copy);
    }

    /**
     * Создать бокс на основе шаблона. Окно выдачи обязательно (приходит от партнёра);
     * цена/кол-во/скидка берутся из шаблона, если не переопределены.
     */
    public Box createBox(UUID partnerId, UUID templateId, String titleOverride,
                         BigDecimal priceOverride, Integer quantityOverride,
                         Instant pickupStart, Instant pickupEnd) {
        BoxTemplate t = ownedBy(partnerId, templateId);
        if (pickupStart == null || pickupEnd == null) {
            throw new FoodSaveException("BAD_REQUEST", "pickup window is required");
        }
        BigDecimal price = priceOverride != null ? priceOverride
                : (t.getDefaultPrice() != null ? t.getDefaultPrice() : BigDecimal.ZERO);
        int quantity = quantityOverride != null ? quantityOverride : t.getDefaultQuantity();
        String title = (titleOverride != null && !titleOverride.isBlank()) ? titleOverride : t.getName();

        BoxDtos.CreateBoxRequest req = new BoxDtos.CreateBoxRequest(
                title, t.getDescription(), price, quantity, pickupStart, pickupEnd,
                PricingMode.MANUAL, t.getDefaultDiscountPercent(), t.getImageUrl(), itemsOf(t), null);
        Box created = boxes.create(partnerId, req);
        t.markUsed();
        return created;
    }

    /** Состав шаблона → позиции бокса (пусто — бокс без состава, как раньше). */
    private static List<BoxDtos.BoxItemRequest> itemsOf(BoxTemplate t) {
        List<BoxTemplate.Item> items = t.getItems();
        if (items.isEmpty()) return null;
        return items.stream().map(i -> new BoxDtos.BoxItemRequest(i.menuItemId(), i.name(),
                i.price() == null ? BigDecimal.ZERO : i.price(), i.quantity())).toList();
    }

    private BoxTemplate ownedBy(UUID partnerId, UUID id) {
        BoxTemplate t = templates.findById(id)
                .orElseThrow(() -> new NotFoundException("BoxTemplate", id.toString()));
        if (!t.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Template belongs to another partner");
        }
        return t;
    }
}
