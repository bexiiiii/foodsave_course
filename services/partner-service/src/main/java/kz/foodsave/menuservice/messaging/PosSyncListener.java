package kz.foodsave.menuservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.menuservice.application.MenuService;
import kz.foodsave.menuservice.application.PosCategoryService;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.pos.PosCategorySyncedEvent;
import kz.foodsave.shared.domain.event.pos.PosMenuItemSyncedEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

@Component
public class PosSyncListener {

    private static final Logger log = LoggerFactory.getLogger(PosSyncListener.class);

    private final MenuService menu;
    private final PosCategoryService categories;
    private final ObjectMapper mapper;

    public PosSyncListener(MenuService menu, PosCategoryService categories, ObjectMapper mapper) {
        this.menu = menu;
        this.categories = categories;
        this.mapper = mapper;
    }

    @RabbitListener(queues = RabbitExchanges.Queues.POS_CATEGORY_SYNCED)
    public void onPosCategory(FoodSaveEvent<Object> envelope) {
        try {
            PosCategorySyncedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<PosCategorySyncedEvent>() {});
            categories.upsertFromPos(
                    ev.partnerId(),
                    ev.externalId(),
                    ev.parentExternalId(),
                    ev.name(),
                    ev.sortOrder(),
                    ev.hidden()
            );
        } catch (Exception e) {
            log.warn("Failed to apply POS category event: {}", e.getMessage());
            throw e; // → retry / DLQ
        }
    }

    @RabbitListener(queues = RabbitExchanges.Queues.POS_MENU_ITEM_SYNCED)
    public void onPosItem(FoodSaveEvent<Object> envelope) {
        try {
            PosMenuItemSyncedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<PosMenuItemSyncedEvent>() {});
            menu.upsertFromPos(
                    ev.partnerId(),
                    ev.externalId(),
                    ev.categoryExternalId(),
                    ev.name(),
                    ev.description(),
                    ev.price() == null ? BigDecimal.ZERO : ev.price(),
                    ev.stockQuantity(),
                    ev.imageUrl(),
                    ev.weightGrams(),
                    ev.caloriesKcal(),
                    ev.hidden()
            );
        } catch (Exception e) {
            log.warn("Failed to apply POS item event: {}", e.getMessage());
            throw e; // → retry / DLQ
        }
    }
}
