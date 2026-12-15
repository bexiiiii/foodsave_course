package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxScheduleRule;
import kz.foodsave.boxservice.domain.BoxTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * Создаёт бокс по правилу в ИЗОЛИРОВАННОЙ транзакции (REQUIRES_NEW), чтобы сбой
 * создания не помечал внешнюю транзакцию reconciler как rollback-only и не мешал
 * записать FAILED-run + продвинуть правило.
 */
@Component
public class ScheduledBoxFactory {

    private final BoxTemplateService templateService;
    private final PlatformSettingsService settings;

    public ScheduledBoxFactory(BoxTemplateService templateService, PlatformSettingsService settings) {
        this.templateService = templateService;
        this.settings = settings;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Box createForRule(BoxScheduleRule rule, Instant slot) {
        BoxTemplate t = templateService.get(rule.getPartnerId(), rule.getTemplateId());
        int minutes = t.getDefaultPickupDurationMinutes() > 0
                ? t.getDefaultPickupDurationMinutes() : settings.defaultPickupDurationMinutes();
        return templateService.createBox(rule.getPartnerId(), rule.getTemplateId(),
                null, null, rule.getQuantity(), slot, slot.plus(Duration.ofMinutes(minutes)));
    }
}
