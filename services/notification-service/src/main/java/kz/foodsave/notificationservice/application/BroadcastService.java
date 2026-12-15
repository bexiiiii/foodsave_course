package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.Broadcast;
import kz.foodsave.notificationservice.domain.NotificationTemplate;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class BroadcastService {

    private static final Logger log = LoggerFactory.getLogger(BroadcastService.class);

    private final Repos.BroadcastRepo broadcasts;
    private final Repos.TemplateRepo templates;
    private final NotificationService notifications;
    private final Repos.UserDeviceRepo devices;
    private final Repos.InAppNotificationRepo inbox;
    private final kz.foodsave.notificationservice.grpc.NeighbourClients neighbours;
    private final PersonalOffers personalOffers;
    private final org.springframework.transaction.support.TransactionTemplate claimTx;

    public BroadcastService(Repos.BroadcastRepo broadcasts, Repos.TemplateRepo templates,
                            NotificationService notifications, Repos.UserDeviceRepo devices,
                            Repos.InAppNotificationRepo inbox,
                            kz.foodsave.notificationservice.grpc.NeighbourClients neighbours,
                            PersonalOffers personalOffers,
                            org.springframework.transaction.PlatformTransactionManager txManager) {
        this.personalOffers = personalOffers;
        this.claimTx = new org.springframework.transaction.support.TransactionTemplate(txManager);
        this.claimTx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.broadcasts = broadcasts;
        this.templates = templates;
        this.notifications = notifications;
        this.devices = devices;
        this.inbox = inbox;
        this.neighbours = neighbours;
    }

    /** Шаблоны рассылки по каналу — чтобы админ выбирал готовый текст, а не вбивал id руками. */
    @Transactional(readOnly = true)
    public List<NotificationTemplate> templatesByChannel(String channel) {
        return templates.findByPk_ChannelOrderByPk_Id(channel);
    }

    public Broadcast create(String templateId, String channel, String locale, String title, String body,
                            String audience, String audienceParam, List<UUID> explicitUserIds,
                            Instant scheduledAt, UUID createdBy) {
        String ids = (explicitUserIds == null || explicitUserIds.isEmpty()) ? null
                : explicitUserIds.stream().map(UUID::toString).reduce((a, b) -> a + "," + b).orElse(null);
        Instant when = scheduledAt == null ? Instant.now() : scheduledAt;
        Broadcast b = new Broadcast(templateId, channel, locale, title, body,
                audience, audienceParam, ids, when, createdBy);
        return broadcasts.save(b);
    }

    @Transactional(readOnly = true)
    public Page<Broadcast> history(Pageable pageable) {
        Page<Broadcast> page = broadcasts.findAllByOrderByCreatedAtDesc(pageable);
        attachReadStats(page.getContent());
        return page;
    }

    /** «Прочитали N из M» — одним сгруппированным запросом на страницу истории. */
    private void attachReadStats(List<Broadcast> list) {
        if (list.isEmpty()) return;
        java.util.Map<UUID, Broadcast> byId = new java.util.HashMap<>();
        list.forEach(b -> byId.put(b.getId(), b));
        for (Object[] row : inbox.readStatsByBroadcast(byId.keySet())) {
            Broadcast b = byId.get((UUID) row[0]);
            if (b != null) b.setReadStats(((Number) row[1]).longValue(),
                    row[2] == null ? 0 : ((Number) row[2]).longValue());
        }
    }

    @Transactional(readOnly = true)
    public Broadcast get(UUID id) {
        Broadcast b = broadcasts.findById(id).orElseThrow(() -> new NotFoundException("Broadcast", id.toString()));
        attachReadStats(List.of(b));
        return b;
    }

    public Broadcast cancel(UUID id) {
        Broadcast b = get(id);
        if (!Broadcast.Status.SCHEDULED.name().equals(b.getStatus())) {
            throw new ConflictException("Only SCHEDULED broadcast can be cancelled");
        }
        b.markCancelled();
        return b;
    }

    /** Отправить созревшую рассылку. Сейчас рассылка по EXPLICIT-списку; сегменты — задел. */
    @Transactional
    public void dispatch(UUID id) {
        // SENDING фиксируем отдельной транзакцией ДО отправки. Раньше статус менялся в той же
        // длинной транзакции: при её откате пуши уже ушли, а рассылка оставалась SCHEDULED,
        // и диспетчер (каждые 30 с) отправлял её всем заново. Теперь откат оставит SENDING —
        // лучше не дослать, чем слать повторно.
        Integer claimed = claimTx.execute(status -> broadcasts.claimForSending(id));
        if (claimed == null || claimed == 0) return;
        Broadcast b = broadcasts.findById(id).orElse(null);
        if (b == null) return;

        List<UUID> recipients = resolveRecipients(b);
        if (recipients.isEmpty()) {
            log.info("broadcast {} has no resolvable recipients (audience={})", id, b.getAudience());
            b.markSent(0, 0, 0);
            return;
        }
        if (PersonalOffers.AUDIENCE.equals(b.getAudience())) {
            try {
                PersonalOffers.Plan plan = personalOffers.plan(recipients, b.getTitle(), b.getBody());
                if (plan.messages().isEmpty()) {
                    log.info("broadcast {}: no live boxes to offer, nothing sent", id);
                    b.markSent(0, 0, 0);
                    return;
                }
                NotificationService.FanoutResult res = notifications.fanoutPersonal(
                        b.getId(), plan.messages(), plan.pushTo(), b.getTemplateId());
                b.markSent(res.inboxCount(), res.sent(), res.failed());
            } catch (Exception e) {
                log.warn("personal broadcast {} failed: {}", id, e.getMessage());
                b.markFailed(e.getMessage());
            }
            return;
        }
        try {
            String appContext = "ALL_PARTNERS".equals(b.getAudience()) ? "PARTNER_PRO" : "CUSTOMER";
            NotificationService.FanoutResult res = notifications.fanout(
                    b.getId(), recipients, b.getTemplateId(), b.getTitle(), b.getBody(), appContext);
            b.markSent(res.inboxCount(), res.sent(), res.failed());
        } catch (Exception e) {
            log.warn("broadcast {} dispatch failed: {}", id, e.getMessage());
            b.markFailed(e.getMessage());
        }
    }

    /**
     * Кому уйдёт рассылка.
     *
     * <p>Доставить пуш можно только на живое устройство, поэтому получателей
     * берём из таблицы устройств, а не из списка людей: «всем покупателям»
     * значит «всем, у кого стоит приложение покупателя и включены
     * уведомления». Раньше любая аудитория, кроме явного списка, молча
     * возвращала пусто, и рассылка уходила в никуда.</p>
     */
    private List<UUID> resolveRecipients(Broadcast b) {
        String audience = b.getAudience() == null ? "EXPLICIT" : b.getAudience();
        return switch (audience) {
            case "ALL_CUSTOMERS", PersonalOffers.AUDIENCE -> allCustomers();
            // Партнёрское приложение регистрирует устройства как PARTNER_PRO.
            case "ALL_PARTNERS" -> devices.findUserIdsByApp("PARTNER_PRO");
            // Сотрудники одного заведения приходят явным списком: админка
            // знает, кто там работает, и присылает их идентификаторы.
            default -> explicitRecipients(b);
        };
    }

    /**
     * Все активные покупатели из user-service — во входящие попадут и те, кто
     * не дал разрешение на пуши. Плюс владельцы устройств, на случай если
     * user-service не ответил: тогда рассылка хотя бы уйдёт пушем, как раньше.
     */
    private List<UUID> allCustomers() {
        java.util.LinkedHashSet<UUID> out = new java.util.LinkedHashSet<>();
        neighbours.activeUserIds().ifPresent(out::addAll);
        out.addAll(devices.findUserIdsByApp("CUSTOMER"));
        return new ArrayList<>(out);
    }

    private List<UUID> explicitRecipients(Broadcast b) {
        List<UUID> out = new ArrayList<>();
        if (b.getExplicitUserIds() != null) {
            for (String s : b.getExplicitUserIds().split(",")) {
                if (!s.isBlank()) out.add(UUID.fromString(s.trim()));
            }
        }
        return out;
    }
}
