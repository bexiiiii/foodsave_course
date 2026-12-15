package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.ModerationItem;
import kz.foodsave.adminplatform.domain.Repositories.ModerationItemRepository;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Единая очередь модерации (screen 93). */
@Service
@Transactional
public class ModerationService {

    private static final Duration SLA = Duration.ofHours(24);

    private final ModerationItemRepository repo;
    private final AuditService audit;

    public ModerationService(ModerationItemRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    public ModerationItem enqueue(String objectType, UUID objectId, String title,
                                  String summary, String sourceEvent) {
        return repo.save(new ModerationItem(objectType, objectId, title, summary,
                sourceEvent, Instant.now().plus(SLA)));
    }

    @Transactional(readOnly = true)
    public Page<ModerationItem> list(String objectType, String status, Pageable pageable) {
        // Без статуса — всё, что ещё ждёт решения: и свободное, и взятое в работу.
        // Взятый модератором объект раньше пропадал из очереди по умолчанию.
        // Можно передать несколько статусов через запятую.
        java.util.List<String> st = (status == null || status.isBlank())
                ? java.util.List.of(ModerationItem.Status.OPEN.name(), ModerationItem.Status.ASSIGNED.name())
                : java.util.Arrays.stream(status.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty()).toList();
        return (objectType == null || objectType.isBlank())
                ? repo.findByStatusInOrderByCreatedAtAsc(st, pageable)
                : repo.findByObjectTypeAndStatusInOrderByCreatedAtAsc(objectType, st, pageable);
    }

    @Transactional(readOnly = true)
    public Map<String, Long> counts() {
        return Map.of(
                "PARTNER", repo.countByObjectTypeAndStatus("PARTNER", "OPEN"),
                "REVIEW", repo.countByObjectTypeAndStatus("REVIEW", "OPEN"),
                "STORY", repo.countByObjectTypeAndStatus("STORY", "OPEN"),
                "BANNER", repo.countByObjectTypeAndStatus("BANNER", "OPEN"),
                "DISPUTE", repo.countByObjectTypeAndStatus("DISPUTE", "OPEN"),
                "DOCUMENT", repo.countByObjectTypeAndStatus("DOCUMENT", "OPEN"),
                "TOTAL_OPEN", repo.countByStatus("OPEN"));
    }

    public ModerationItem assign(UUID id, UUID adminId) {
        ModerationItem m = get(id);
        m.assign(adminId);
        return m;
    }

    public ModerationItem decide(UUID id, ModerationItem.Status decision, String comment, UUID adminId) {
        ModerationItem m = get(id);
        m.decide(decision, comment, adminId);
        audit.record("MODERATION_" + decision, m.getObjectType(),
                m.getObjectId() == null ? null : m.getObjectId().toString(), null, null, comment);
        return m;
    }

    public ModerationItem note(UUID id, String note) {
        ModerationItem m = get(id);
        m.addNote(note);
        return m;
    }

    private ModerationItem get(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("ModerationItem", id.toString()));
    }
}
