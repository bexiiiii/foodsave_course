package kz.foodsave.supportservice.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Считает SLA-дедлайн от момента создания. Порог конфигурируется (foodsave.support.sla-hours). */
@Component
public class SlaPolicy {

    private final long slaHours;

    public SlaPolicy(@Value("${foodsave.support.sla-hours:24}") long slaHours) {
        this.slaHours = slaHours;
    }

    public Instant dueFrom(Instant createdAt) {
        return createdAt.plus(Duration.ofHours(slaHours));
    }
}
