package kz.foodsave.supportservice.application;

import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.supportservice.domain.MessageAuthorType;
import kz.foodsave.supportservice.domain.SupportAudit;
import kz.foodsave.supportservice.domain.SupportAuditRepository;
import kz.foodsave.supportservice.domain.Ticket;
import kz.foodsave.supportservice.domain.TicketMessage;
import kz.foodsave.supportservice.domain.TicketMessageRepository;
import kz.foodsave.supportservice.domain.TicketRepository;
import kz.foodsave.supportservice.domain.TicketStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TicketService {

    private final TicketRepository tickets;
    private final TicketMessageRepository messages;
    private final SupportAuditRepository audit;
    private final SlaPolicy sla;
    private final EventPublisher events;
    private final boolean autoReplyEnabled;
    private final String autoReplyText;

    public TicketService(TicketRepository tickets, TicketMessageRepository messages,
                         SupportAuditRepository audit, SlaPolicy sla, EventPublisher events,
                         @Value("${foodsave.support.auto-reply.enabled:true}") boolean autoReplyEnabled,
                         @Value("${foodsave.support.auto-reply.text:}") String autoReplyText) {
        this.tickets = tickets;
        this.messages = messages;
        this.audit = audit;
        this.sla = sla;
        this.events = events;
        this.autoReplyEnabled = autoReplyEnabled;
        this.autoReplyText = (autoReplyText == null || autoReplyText.isBlank()) ? DEFAULT_AUTO_REPLY : autoReplyText;
    }

    /** Текст автоответа, если foodsave.support.auto-reply.text не задан. */
    public static final String DEFAULT_AUTO_REPLY =
            "Мы взяли ваше обращение в работу. Специалист поддержки уже разбирается "
                    + "и ответит вам здесь в ближайшее время.";

    @Transactional
    public Ticket create(UUID userId, String subject, String category, String reason,
                         UUID orderId, UUID partnerId, String firstMessage) {
        Instant now = Instant.now();
        Ticket t = new Ticket(userId, partnerId, orderId,
                category == null ? "GENERAL" : category, reason, subject, sla.dueFrom(now));
        tickets.save(t);
        if (firstMessage != null && !firstMessage.isBlank()) {
            messages.save(new TicketMessage(t.getId(), MessageAuthorType.USER, userId, firstMessage, false));
            t.touchReply(now);
        }
        // Команде — во «Входящие» админки и пушем дежурному (notification-service).
        Map<String, String> payload = new java.util.HashMap<>();
        payload.put("ticketId", t.getId().toString());
        payload.put("userId", userId.toString());
        payload.put("subject", subject == null ? "" : subject);
        payload.put("category", t.getCategory() == null ? "" : t.getCategory());
        payload.put("message", firstMessage == null ? "" : firstMessage);
        if (orderId != null) payload.put("orderId", orderId.toString());
        publishAfterCommit(RabbitExchanges.Routing.TICKET_CREATED, payload, "TICKET_CREATED");
        return t;
    }

    /** Публикуем после коммита — не будим админа из-за откатившейся записи. */
    private void publishAfterCommit(String routing, Map<String, String> payload, String type) {
        Runnable publish = () -> {
            try {
                events.publish(RabbitExchanges.SUPPORT_EVENTS, routing, payload, type);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(TicketService.class)
                        .warn("publish {} failed: {}", type, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publish.run(); }
            });
        } else {
            publish.run();
        }
    }

    /**
     * Обращение от имени поддержки: команда сама пишет покупателю. Владелец —
     * покупатель, первое сообщение — от поддержки, статус «ждём покупателя».
     * Покупатель получает сообщение во входящие приложения и пушем.
     */
    @Transactional
    public Ticket createBySupport(UUID userId, String subject, String message, UUID orderId,
                                  UUID adminId, String role) {
        Instant now = Instant.now();
        Ticket t = new Ticket(userId, null, orderId, "GENERAL", "SUPPORT_INITIATED", subject, null);
        tickets.save(t);
        audit.save(new SupportAudit(adminId, role, "TICKET_CREATE_BY_SUPPORT", "TICKET", t.getId(),
                "user=" + userId));
        addMessage(t, MessageAuthorType.SUPPORT, adminId, message, false);
        t.changeStatus(TicketStatus.WAITING_USER);
        return t;
    }

    /**
     * Обращение от автоматизации админки (неявки, отмены, низкий рейтинг…): попадает в очередь
     * поддержки как новое, первое сообщение — внутренняя заметка системы, покупатель его не видит.
     */
    @Transactional
    public Ticket createByAutomation(UUID userId, UUID partnerId, UUID orderId, String subject, String note) {
        Instant now = Instant.now();
        String title = subject == null || subject.isBlank() ? "Автоматизация" : subject;
        Ticket t = new Ticket(userId, partnerId, orderId, "AUTOMATION", "AUTOMATION",
                title.length() > 255 ? title.substring(0, 255) : title, sla.dueFrom(now));
        tickets.save(t);
        if (note != null && !note.isBlank()) {
            messages.save(new TicketMessage(t.getId(), MessageAuthorType.SYSTEM, null, note, true));
        }
        audit.save(new SupportAudit(null, "SYSTEM", "TICKET_CREATE_BY_AUTOMATION", "TICKET", t.getId(),
                "user=" + userId));
        return t;
    }

    /** Покупатель открыл своё обращение — админка покажет «Просмотрено». */
    @Transactional
    public void markSeenByCustomer(UUID ticketId) {
        tickets.findById(ticketId).ifPresent(t -> t.markSeenByCustomer(Instant.now()));
    }

    @Transactional
    public Ticket openDispute(UUID userId, UUID orderId, String reason, String description) {
        Instant now = Instant.now();
        Ticket t = new Ticket(userId, null, orderId, "DISPUTE", reason,
                "Спор по заказу", sla.dueFrom(now));
        tickets.save(t);
        if (description != null && !description.isBlank()) {
            messages.save(new TicketMessage(t.getId(), MessageAuthorType.USER, userId, description, false));
            t.touchReply(now);
        }
        events.publish(RabbitExchanges.SUPPORT_EVENTS, RabbitExchanges.Routing.DISPUTE_OPENED,
                Map.of("ticketId", t.getId().toString(),
                        "orderId", orderId.toString(),
                        "userId", userId.toString(),
                        "reason", reason == null ? "" : reason),
                "DISPUTE_OPENED");
        return t;
    }

    @Transactional(readOnly = true)
    public Page<Ticket> myTickets(UUID userId, Pageable pageable) {
        return tickets.findByUserIdOrderByCreatedAtDesc(userId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<Ticket> adminList(TicketStatus status, UUID assignedAdminId, Pageable pageable) {
        if (status != null) return tickets.findByStatusOrderByCreatedAtDesc(status, pageable);
        if (assignedAdminId != null) return tickets.findByAssignedAdminIdOrderByCreatedAtDesc(assignedAdminId, pageable);
        return tickets.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Ticket get(UUID id) {
        return tickets.findById(id).orElseThrow(() -> new NotFoundException("Ticket", id.toString()));
    }

    @Transactional(readOnly = true)
    public List<TicketMessage> messages(UUID ticketId, boolean includeInternal) {
        return includeInternal
                ? messages.findByTicketIdOrderByCreatedAtAsc(ticketId)
                : messages.findByTicketIdAndInternalFalseOrderByCreatedAtAsc(ticketId);
    }

    @Transactional
    public TicketMessage addMessage(UUID ticketId, MessageAuthorType authorType, UUID authorId,
                                    String body, boolean internal) {
        return addMessage(get(ticketId), authorType, authorId, body, internal);
    }

    private TicketMessage addMessage(Ticket t, MessageAuthorType authorType, UUID authorId,
                                     String body, boolean internal) {
        UUID ticketId = t.getId();
        TicketMessage m = messages.save(new TicketMessage(ticketId, authorType, authorId, body, internal));
        if (!internal && authorType == MessageAuthorType.SUPPORT) {
            t.markSupportMessage(m.getId(), m.getCreatedAt());
            notifyCustomer(t, m);
        }
        if (!internal) {
            t.touchReply(Instant.now());
            // Ответ поддержки → ждём пользователя; ответ пользователя → в работу
            if (authorType == MessageAuthorType.SUPPORT && t.getStatus() == TicketStatus.OPEN) {
                t.changeStatus(TicketStatus.WAITING_USER);
            } else if (authorType == MessageAuthorType.USER && t.getStatus() == TicketStatus.WAITING_USER) {
                t.changeStatus(TicketStatus.IN_PROGRESS);
            }
            if (authorType == MessageAuthorType.USER) {
                Map<String, String> payload = new java.util.HashMap<>();
                payload.put("ticketId", ticketId.toString());
                payload.put("messageId", m.getId().toString());
                payload.put("userId", t.getUserId().toString());
                payload.put("subject", t.getSubject() == null ? "" : t.getSubject());
                payload.put("body", body == null ? "" : body);
                publishAfterCommit(RabbitExchanges.Routing.TICKET_CUSTOMER_REPLY, payload, "TICKET_CUSTOMER_REPLY");
            }
        }
        return m;
    }

    /**
     * Ответ поддержки уходит покупателю через notification-service: запись во
     * входящих (её id = id сообщения, по нему админка видит «прочитано») и пуш.
     * Публикуем после коммита, чтобы не уведомить об откатившемся сообщении.
     */
    private void notifyCustomer(Ticket t, TicketMessage m) {
        Map<String, String> payload = new java.util.HashMap<>();
        payload.put("ticketId", t.getId().toString());
        payload.put("messageId", m.getId().toString());
        payload.put("userId", t.getUserId().toString());
        payload.put("subject", t.getSubject() == null ? "" : t.getSubject());
        payload.put("body", m.getBody());
        if (t.getOrderId() != null) payload.put("orderId", t.getOrderId().toString());
        Runnable publish = () -> events.publish(RabbitExchanges.SUPPORT_EVENTS,
                RabbitExchanges.Routing.TICKET_SUPPORT_MESSAGE, payload, "TICKET_SUPPORT_MESSAGE");
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publish.run(); }
            });
        } else {
            publish.run();
        }
    }

    @Transactional
    public Ticket changeStatus(UUID ticketId, TicketStatus next, UUID adminId, String role) {
        Ticket t = get(ticketId);
        t.changeStatus(next);
        audit.save(new SupportAudit(adminId, role, "TICKET_STATUS_" + next, "TICKET", ticketId, null));
        if (next == TicketStatus.IN_PROGRESS) {
            maybeAutoReply(t);
        }
        return t;
    }

    @Transactional
    public Ticket assign(UUID ticketId, UUID assigneeId, UUID adminId, String role) {
        Ticket t = get(ticketId);
        t.assign(assigneeId);
        audit.save(new SupportAudit(adminId, role, "TICKET_ASSIGN", "TICKET", ticketId,
                "assignee=" + assigneeId));
        if (assigneeId != null) {
            maybeAutoReply(t);
        }
        return t;
    }

    /**
     * Автоответ покупателю «Мы взяли ваше обращение в работу…» — один раз на тикет,
     * при первом назначении или переводе в IN_PROGRESS. Не шлём, если выключено
     * (foodsave.support.auto-reply.enabled=false), если обращение начала сама поддержка
     * или тикет уже закрыт. Сообщение SYSTEM, видно покупателю, уходит ему пушем.
     */
    void maybeAutoReply(Ticket t) {
        if (!autoReplyEnabled || t.getAutoReplySentAt() != null) return;
        if ("SUPPORT_INITIATED".equals(t.getReason())) return;
        if (t.getStatus() == TicketStatus.RESOLVED || t.getStatus() == TicketStatus.CLOSED) return;
        TicketMessage m = messages.save(
                new TicketMessage(t.getId(), MessageAuthorType.SYSTEM, null, autoReplyText, false));
        t.markAutoReplySent(m.getCreatedAt());
        t.markSupportMessage(m.getId(), m.getCreatedAt());
        notifyCustomer(t, m);
    }

    public boolean slaBreached(Ticket t, Instant now) {
        return t.getSlaDueAt() != null
                && t.getStatus() != TicketStatus.RESOLVED
                && t.getStatus() != TicketStatus.CLOSED
                && now.isAfter(t.getSlaDueAt());
    }

    public long countByUser(UUID userId) {
        return tickets.countByUserId(userId);
    }

    public long countOpenDisputes() {
        return tickets.countByCategoryAndStatusNotIn("DISPUTE",
                List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED));
    }
}
