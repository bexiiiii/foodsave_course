package kz.foodsave.adminplatform.application.automation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.adminplatform.application.FraudService;
import kz.foodsave.adminplatform.domain.ActionType;
import kz.foodsave.adminplatform.domain.AutomationEngineRepositories.AutomationFactRepository;
import kz.foodsave.adminplatform.domain.AutomationEngineRepositories.AutomationLogRepository;
import kz.foodsave.adminplatform.domain.AutomationExecution;
import kz.foodsave.adminplatform.domain.AutomationFact;
import kz.foodsave.adminplatform.domain.AutomationRule;
import kz.foodsave.adminplatform.domain.Repositories.AutomationRuleRepository;
import kz.foodsave.adminplatform.domain.TriggerType;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Движок автоматизаций: по событию или плановой проверке находит подходящие правила,
 * проверяет условия, выдерживает паузу по объекту и выполняет действия. Каждое действие —
 * отдельная строка журнала (SUCCESS / FAILED / SKIPPED) с объектом и источником запуска.
 */
@Service
public class AutomationEngine {

    private static final Logger log = LoggerFactory.getLogger(AutomationEngine.class);
    static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Сообщение покупателю или команде заведения — доставляет notification-service. */
    public static final String ROUTING_MESSAGE = "automation.message";
    /** Обращение в очередь поддержки — создаёт support-service. */
    public static final String ROUTING_TICKET = "automation.ticket";

    /** Виды фактов в automation_facts. */
    public static final String FACT_NO_SHOW = "NO_SHOW";
    public static final String FACT_PARTNER_CANCEL = "PARTNER_CANCEL";
    public static final String FACT_REVIEW = "REVIEW";
    public static final String FACT_TICKET = "TICKET";
    public static final String FACT_CHURN = "CHURN";

    private final AutomationRuleRepository rules;
    private final AutomationLogRepository logRepo;
    private final AutomationFactRepository facts;
    private final AutomationGrpc grpc;
    private final EventPublisher events;
    private final FraudService fraud;
    private final Map<UUID, String> partnerNames = new ConcurrentHashMap<>();

    public AutomationEngine(AutomationRuleRepository rules, AutomationLogRepository logRepo,
                            AutomationFactRepository facts, AutomationGrpc grpc, EventPublisher events,
                            FraudService fraud) {
        this.rules = rules;
        this.logRepo = logRepo;
        this.facts = facts;
        this.grpc = grpc;
        this.events = events;
        this.fraud = fraud;
    }

    /**
     * Объект, по которому сработало правило, и его факты.
     *
     * @param values факты для условий и подстановок в текст: rating, customerNoShows, boxesLeft…
     */
    public record Facts(String objectType, UUID objectId, String label, UUID partnerId, UUID customerId,
                        UUID orderId, Map<String, Object> values) {
        Facts with(String key, Object value) {
            Map<String, Object> v = new LinkedHashMap<>(values);
            v.put(key, value);
            return new Facts(objectType, objectId, label, partnerId, customerId, orderId, v);
        }
    }

    /** Итог запуска: сколько объектов подошло и что с действиями. samples — первые объекты. */
    public record RunResult(int checked, int matched, int executed, int skipped, int failed, List<String> samples) {
        static RunResult empty() {
            return new RunResult(0, 0, 0, 0, 0, List.of());
        }
    }

    /* ------------------------------------------------------------------ */
    /* События                                                             */
    /* ------------------------------------------------------------------ */

    /** Сохранить факт события (для окон «за N дней» и проверки на истории). */
    @Transactional
    public void remember(String kind, Facts f, Instant at) {
        String data;
        try {
            Map<String, Object> d = new LinkedHashMap<>(f.values());
            d.put("label", f.label());
            d.put("objectType", f.objectType());
            d.put("orderId", f.orderId() == null ? null : f.orderId().toString());
            data = JSON.writeValueAsString(d);
        } catch (Exception e) {
            data = null;
        }
        facts.save(new AutomationFact(kind, f.partnerId(), f.customerId(), f.objectId(), data, at));
    }

    /** Событие платформы: все активные правила этого триггера. */
    @Transactional
    public void onEvent(TriggerType trigger, Facts f) {
        for (AutomationRule r : rules.findByActiveTrue()) {
            if (r.getTriggerType() != trigger || r.isDeleted()) continue;
            try {
                apply(r, enrich(r, f), "EVENT", false, new int[5], new ArrayList<>());
            } catch (Exception e) {
                log.warn("automation rule {} failed on {}: {}", r.getId(), trigger, e.getMessage());
            }
        }
    }

    /** Добавить к фактам события счётчики за окно правила. */
    Facts enrich(AutomationRule r, Facts f) {
        RuleConfig cfg = RuleConfig.parse(r.getActionConfig());
        Instant after = Instant.now().minus(Duration.ofDays(Math.max(1, cfg.intParam("windowDays", 30))));
        return switch (r.getTriggerType()) {
            case ORDER_NO_SHOW -> f
                    .with("customerNoShows", f.customerId() == null ? 0
                            : facts.countByKindAndCustomerIdAndOccurredAtAfter(FACT_NO_SHOW, f.customerId(), after))
                    .with("partnerNoShows", f.partnerId() == null ? 0
                            : facts.countByKindAndPartnerIdAndOccurredAtAfter(FACT_NO_SHOW, f.partnerId(), after));
            case PARTNER_CANCELLED -> f.with("partnerCancels", f.partnerId() == null ? 0
                    : facts.countByKindAndPartnerIdAndOccurredAtAfter(FACT_PARTNER_CANCEL, f.partnerId(), after));
            case PARTNER_RATING -> {
                if (f.partnerId() == null) yield f;
                try {
                    var rating = grpc.rating(f.partnerId());
                    yield f.with("avgRating", Math.round(rating.getAvgRating() * 100) / 100.0).with("reviews", rating.getCount());
                } catch (Exception e) {
                    log.warn("rating for partner {} unavailable: {}", f.partnerId(), e.getMessage());
                    yield f;
                }
            }
            default -> f;
        };
    }

    /* ------------------------------------------------------------------ */
    /* Плановые правила                                                    */
    /* ------------------------------------------------------------------ */

    /** Кандидаты планового правила прямо сейчас. */
    List<Facts> candidates(AutomationRule r) {
        RuleConfig cfg = RuleConfig.parse(r.getActionConfig());
        List<Facts> out = new ArrayList<>();
        if (r.getTriggerType() == TriggerType.INACTIVITY_DAYS) {
            int days = Math.max(1, cfg.intParam("days", 7));
            for (PartnerResponse p : grpc.activePartners()) {
                UUID id = UUID.fromString(p.getId());
                partnerNames.put(id, p.getName());
                long orders = grpc.partnerOrders(id, days);
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("orders", orders);
                v.put("days", days);
                v.put("partnerName", p.getName());
                v.put("value", orders);
                out.add(new Facts("PARTNER", id, p.getName(), id, null, null, v));
            }
        } else if (r.getTriggerType() == TriggerType.BOX_UNSOLD) {
            Map<String, long[]> left = new LinkedHashMap<>();
            Map<String, String> names = new HashMap<>();
            LocalDate today = LocalDate.now(KZ);
            for (LiveOffer o : grpc.liveOffers()) {
                // Только сегодняшние окна выдачи: завтрашние боксы ещё успеют продать.
                if (o.hasPickupWindowEnd()
                        && !LocalDate.ofInstant(Instant.ofEpochSecond(o.getPickupWindowEnd().getSeconds()), KZ).equals(today)) {
                    continue;
                }
                long[] acc = left.computeIfAbsent(o.getPartnerId(), k -> new long[2]);
                acc[0] += o.getQuantityAvailable();
                acc[1]++;
                names.put(o.getPartnerId(), o.getPartnerName());
            }
            left.forEach((pid, acc) -> {
                UUID id = UUID.fromString(pid);
                String name = names.getOrDefault(pid, pid.substring(0, 8));
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("boxesLeft", acc[0]);
                v.put("offers", acc[1]);
                v.put("partnerName", name);
                v.put("value", acc[0]);
                out.add(new Facts("PARTNER", id, name, id, null, null, v));
            });
        }
        return out;
    }

    /** Плановое правило: проверить всех кандидатов. dryRun — только посчитать, без действий. */
    @Transactional
    public RunResult runScheduled(AutomationRule r, String source, boolean dryRun) {
        int[] c = new int[5];
        List<String> samples = new ArrayList<>();
        for (Facts f : candidates(r)) {
            c[0]++;
            apply(r, f, source, dryRun, c, samples);
        }
        return new RunResult(c[0], c[1], c[2], c[3], c[4], samples);
    }

    /** Событийное правило на фактах за последние 30 дней: сколько раз оно бы сработало. */
    @Transactional(readOnly = true)
    public RunResult previewEvents(AutomationRule r) {
        String kind = switch (r.getTriggerType()) {
            case ORDER_NO_SHOW -> FACT_NO_SHOW;
            case PARTNER_CANCELLED -> FACT_PARTNER_CANCEL;
            case NEW_REVIEW, PARTNER_RATING -> FACT_REVIEW;
            case TICKET_CREATED -> FACT_TICKET;
            case CUSTOMER_CHURN -> FACT_CHURN;
            default -> null;
        };
        if (kind == null) return RunResult.empty();
        int[] c = new int[5];
        List<String> samples = new ArrayList<>();
        for (AutomationFact fact : facts.findTop500ByKindAndOccurredAtAfterOrderByOccurredAtDesc(kind,
                Instant.now().minus(Duration.ofDays(30)))) {
            Map<String, Object> v;
            try {
                v = fact.getData() == null ? new LinkedHashMap<>()
                        : JSON.readValue(fact.getData(), new TypeReference<LinkedHashMap<String, Object>>() {});
            } catch (Exception e) {
                v = new LinkedHashMap<>();
            }
            String label = String.valueOf(v.getOrDefault("label", ""));
            String type = String.valueOf(v.getOrDefault("objectType", "ORDER"));
            Facts f = new Facts(type, fact.getObjectId(), label, fact.getPartnerId(), fact.getCustomerId(), null, v);
            c[0]++;
            apply(r, enrich(r, f), "PREVIEW", true, c, samples);
        }
        return new RunResult(c[0], c[1], c[2], c[3], c[4], samples);
    }

    /* ------------------------------------------------------------------ */
    /* Условия и действия                                                  */
    /* ------------------------------------------------------------------ */

    /** c: [проверено, подошло, выполнено, пропущено, ошибок]. */
    private void apply(AutomationRule r, Facts f, String source, boolean dryRun, int[] c, List<String> samples) {
        RuleConfig cfg = RuleConfig.parse(r.getActionConfig());
        if (!matches(r, cfg, f)) return;
        c[1]++;
        if (samples.size() < 10) samples.add(f.label() == null || f.label().isBlank() ? String.valueOf(f.objectId()) : f.label());
        if (dryRun) return;
        UUID key = f.objectId() != null ? f.objectId() : f.partnerId() != null ? f.partnerId() : f.customerId();
        if (key != null && cfg.cooldown() > 0
                && logRepo.firedSince(r.getId(), key, Instant.now().minus(Duration.ofHours(cfg.cooldown())))) {
            c[3]++;
            return;
        }
        List<RuleConfig.Action> actions = cfg.actionsOrEmpty().isEmpty()
                ? List.of(new RuleConfig.Action(r.getActionType().name(), null, null, null, null, null))
                : cfg.actionsOrEmpty();
        boolean any = false;
        for (RuleConfig.Action a : actions) {
            ActionType type;
            try {
                type = ActionType.valueOf(a.type()).normalized();
            } catch (Exception e) {
                continue;
            }
            String[] outcome = execute(r, type, a, f);
            logRepo.save(AutomationExecution.of(r, type.name(), f.objectType(), key, f.label(), outcome[0], outcome[1], source));
            switch (outcome[0]) {
                case "SUCCESS" -> { c[2]++; any = true; }
                case "FAILED" -> c[4]++;
                default -> c[3]++;
            }
        }
        if (any) {
            r.recordTrigger(Instant.now());
            rules.save(r);
        }
    }

    /** Все условия правила. Без условий в config — старое condition_op / condition_value по главному факту. */
    boolean matches(AutomationRule r, RuleConfig cfg, Facts f) {
        List<RuleConfig.Condition> conds = cfg.conditionsOrEmpty();
        if (conds.isEmpty()) {
            if (r.getConditionOp() == null || r.getConditionValue() == null) return true;
            Object v = f.values().get(mainFact(r.getTriggerType()));
            BigDecimal actual = number(v);
            return actual != null && r.getConditionOp().test(actual, r.getConditionValue());
        }
        for (RuleConfig.Condition c : conds) {
            if (!test(f.values().get(c.field()), c.op(), c.value())) return false;
        }
        return true;
    }

    static String mainFact(TriggerType t) {
        return switch (t) {
            case ORDER_NO_SHOW -> "customerNoShows";
            case PARTNER_CANCELLED -> "partnerCancels";
            case NEW_REVIEW -> "rating";
            case PARTNER_RATING -> "avgRating";
            case INACTIVITY_DAYS -> "orders";
            case BOX_UNSOLD -> "boxesLeft";
            case CUSTOMER_CHURN -> "daysSinceOrder";
            default -> "value";
        };
    }

    static boolean test(Object actualRaw, String op, String expected) {
        if (op == null || expected == null) return true;
        BigDecimal a = number(actualRaw);
        BigDecimal e = number(expected);
        if (a != null && e != null) {
            int cmp = a.compareTo(e);
            return switch (op) {
                case "GE" -> cmp >= 0;
                case "GT" -> cmp > 0;
                case "LE" -> cmp <= 0;
                case "LT" -> cmp < 0;
                case "NE" -> cmp != 0;
                default -> cmp == 0;
            };
        }
        String s = actualRaw == null ? "" : actualRaw.toString();
        return switch (op) {
            case "NE" -> !s.equalsIgnoreCase(expected);
            case "EQ" -> s.equalsIgnoreCase(expected);
            default -> false;
        };
    }

    private static BigDecimal number(Object v) {
        if (v == null) return null;
        if (v instanceof Boolean b) return b ? BigDecimal.ONE : BigDecimal.ZERO;
        try {
            return new BigDecimal(v.toString().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** [result, detail]. */
    private String[] execute(AutomationRule r, ActionType type, RuleConfig.Action a, Facts f) {
        String title = fill(a.title(), f, r.getName());
        String text = fill(a.text(), f, defaultText(r, f));
        try {
            switch (type) {
                case NOTIFY_ADMIN -> {
                    Map<String, Object> p = new HashMap<>();
                    p.put("eventType", "AUTOMATION_" + r.getTriggerType().name());
                    p.put("severity", a.severity() == null ? "WARNING" : a.severity());
                    p.put("resourceType", f.partnerId() != null ? "Partner" : f.customerId() != null ? "User" : f.objectType());
                    UUID res = f.partnerId() != null ? f.partnerId() : f.customerId() != null ? f.customerId() : f.objectId();
                    if (res != null) p.put("resourceId", res.toString());
                    p.put("title", title);
                    p.put("body", text);
                    p.put("type", "AUTOMATION");
                    p.put("metadata", Map.of("ruleId", r.getId().toString(), "ruleName", r.getName()));
                    events.publish(RabbitExchanges.ADMIN_EVENTS, RabbitExchanges.Routing.ADMIN_INBOX_ITEM, p, "ADMIN_INBOX_ITEM");
                    return new String[]{"SUCCESS", "Во «Входящие»: " + title};
                }
                case PUSH_CUSTOMER -> {
                    if (f.customerId() == null) return new String[]{"SKIPPED", "У события нет покупателя"};
                    events.publish(RabbitExchanges.ADMIN_EVENTS, ROUTING_MESSAGE, Map.of("audience", "CUSTOMER",
                            "userId", f.customerId().toString(), "title", title, "text", text), "AUTOMATION_MESSAGE");
                    return new String[]{"SUCCESS", "Пуш покупателю: " + title};
                }
                case NOTIFY_PARTNER -> {
                    if (f.partnerId() == null) return new String[]{"SKIPPED", "У события нет заведения"};
                    events.publish(RabbitExchanges.ADMIN_EVENTS, ROUTING_MESSAGE, Map.of("audience", "PARTNER",
                            "partnerId", f.partnerId().toString(), "title", title, "text", text), "AUTOMATION_MESSAGE");
                    return new String[]{"SUCCESS", "Сообщение заведению: " + title};
                }
                case RISK_FLAG -> {
                    boolean partner = "PARTNER".equals(a.subject()) ? f.partnerId() != null : f.customerId() == null;
                    UUID subject = partner ? f.partnerId() : f.customerId();
                    if (subject == null) return new String[]{"SKIPPED", "Не на кого ставить флаг"};
                    String reason = ("AUTOMATION " + r.getName());
                    fraud.raise(partner ? "PARTNER" : "USER", subject.toString(),
                            reason.length() > 64 ? reason.substring(0, 64) : reason,
                            a.score() == null ? 50 : a.score(), text);
                    return new String[]{"SUCCESS", "Флаг риска: " + (partner ? "заведение" : "покупатель")};
                }
                case SUSPEND_PARTNER -> {
                    if (f.partnerId() == null) return new String[]{"SKIPPED", "У события нет заведения"};
                    grpc.suspend(f.partnerId(), "Автоматизация «" + r.getName() + "»: " + text, r.getCreatedBy());
                    return new String[]{"SUCCESS", "Заведение приостановлено"};
                }
                case SUPPORT_TICKET -> {
                    UUID user = f.customerId();
                    if (user == null && f.partnerId() != null) {
                        String kc = grpc.partner(f.partnerId()).getKeycloakUserId();
                        user = kc == null || kc.isBlank() ? null : UUID.fromString(kc);
                    }
                    if (user == null) return new String[]{"SKIPPED", "Не к кому привязать обращение"};
                    Map<String, Object> p = new HashMap<>();
                    p.put("userId", user.toString());
                    if (f.partnerId() != null) p.put("partnerId", f.partnerId().toString());
                    if (f.orderId() != null) p.put("orderId", f.orderId().toString());
                    p.put("subject", title);
                    p.put("message", text);
                    p.put("ruleId", r.getId().toString());
                    events.publish(RabbitExchanges.ADMIN_EVENTS, ROUTING_TICKET, p, "AUTOMATION_TICKET");
                    return new String[]{"SUCCESS", "Обращение: " + title};
                }
                default -> {
                    return new String[]{"SKIPPED", "Действие " + type + " движком не поддерживается"};
                }
            }
        } catch (Exception e) {
            log.warn("automation action {} of rule {} failed: {}", type, r.getId(), e.getMessage());
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new String[]{"FAILED", msg.length() > 500 ? msg.substring(0, 500) : msg};
        }
    }

    private static String defaultText(AutomationRule r, Facts f) {
        return "Сработало правило «" + r.getName() + "»" + (f.label() == null || f.label().isBlank() ? "" : ": " + f.label());
    }

    /** {partnerName}, {rating}, {customerNoShows}… из фактов; пустой шаблон — значение по умолчанию. */
    String fill(String template, Facts f, String fallback) {
        if (template == null || template.isBlank()) return fallback;
        String out = template;
        Map<String, Object> v = new HashMap<>(f.values());
        if (!v.containsKey("partnerName") && f.partnerId() != null) v.put("partnerName", partnerName(f.partnerId()));
        v.putIfAbsent("label", f.label());
        for (var e : v.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", e.getValue() == null ? "" : e.getValue().toString());
        }
        return out;
    }

    String partnerName(UUID id) {
        return partnerNames.computeIfAbsent(id, k -> {
            try {
                String n = grpc.partner(k).getName();
                return n == null || n.isBlank() ? k.toString().substring(0, 8) : n;
            } catch (Exception e) {
                return k.toString().substring(0, 8);
            }
        });
    }
}
