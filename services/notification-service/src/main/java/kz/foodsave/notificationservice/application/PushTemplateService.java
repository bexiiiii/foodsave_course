package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.NotificationTemplate;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Тексты транзакционных уведомлений («Заказ собран», «Заказ отменён», …) для
 * админки: список по каналу, правка по языку, возврат системного текста.
 *
 * <p>Текст берётся из notifications.templates при каждой отправке
 * ({@link NotificationService#send}), поэтому правка действует сразу, без
 * релиза. Переменные — плейсхолдеры {@code {name}}, их подставляет
 * {@link TemplateRenderer}; обязательные — те, что были в системном тексте:
 * без {orderCode} покупатель не заберёт заказ, поэтому их убрать нельзя.</p>
 */
@Service
@Transactional
public class PushTemplateService {

    public static final List<String> LOCALES = List.of("ru", "kz", "en");
    private static final String DEFAULT_LOCALE = "ru";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}");

    /** Пустые, когда нечего сказать (нет причины, нет возврата) — их убирать можно. */
    static final Set<String> OPTIONAL = Set.of("reasonText", "refundText", "moreText");

    /** Подпись и пример значения для превью; переменные вне списка показываются по имени. */
    private static final Map<String, String[]> VARIABLES = new LinkedHashMap<>();
    static {
        VARIABLES.put("boxTitle", new String[]{"Название бокса", "Обеденный бокс"});
        VARIABLES.put("partnerName", new String[]{"Заведение", "Кофейня Арома"});
        VARIABLES.put("orderCode", new String[]{"Код выдачи", "4821"});
        VARIABLES.put("orderNumber", new String[]{"Номер заказа", "FS-10482"});
        VARIABLES.put("orderId", new String[]{"Номер заказа", "10482"});
        VARIABLES.put("pickupWhen", new String[]{"Когда забрать", "сегодня с 18:00 до 21:00"});
        VARIABLES.put("pickupTime", new String[]{"Время выдачи", "18:00–21:00"});
        VARIABLES.put("price", new String[]{"Цена, ₸", "1 490"});
        VARIABLES.put("amount", new String[]{"Сумма, ₸", "2 980"});
        VARIABLES.put("quantity", new String[]{"Количество", "2"});
        VARIABLES.put("distance", new String[]{"Расстояние", "350 м"});
        VARIABLES.put("pickupUntil", new String[]{"До скольки забрать", "до 21:00"});
        VARIABLES.put("moreText", new String[]{"Сколько ещё боксов рядом (может быть пустым)", " · ещё 2 рядом"});
        VARIABLES.put("reasonText", new String[]{"Причина отмены (может быть пустой)", "Причина: заведение закрылось раньше."});
        VARIABLES.put("refundText", new String[]{"Текст о возврате (может быть пустым)", "Деньги вернутся на карту в течение 3 дней."});
        VARIABLES.put("weight", new String[]{"Спасено еды, г", "800"});
        VARIABLES.put("score", new String[]{"Баллы FoodSave Score", "15"});
        VARIABLES.put("rating", new String[]{"Оценка", "5"});
        VARIABLES.put("snippet", new String[]{"Начало отзыва", "Очень вкусно, спасибо!"});
        VARIABLES.put("title", new String[]{"Заголовок от сервиса", "Выплата отправлена"});
        VARIABLES.put("text", new String[]{"Текст от сервиса", "48 500 ₸ поступят на счёт завтра."});
        VARIABLES.put("id", new String[]{"Идентификатор", "10482"});
    }

    public record Variable(String name, String label, String sample, boolean required) {}

    public record LocaleText(String locale, boolean exists, String title, String body,
                             String systemTitle, String systemBody, boolean customized, boolean adminCreated,
                             List<String> requiredVariables, Instant updatedAt, UUID updatedBy,
                             String updatedByName) {}

    public record TemplateView(String templateId, String channel, String type, String typeTitle,
                               String audience, String hint, List<Variable> variables,
                               List<LocaleText> locales) {}

    private final Repos.TemplateRepo templates;

    public PushTemplateService(Repos.TemplateRepo templates) {
        this.templates = templates;
    }

    @Transactional(readOnly = true)
    public List<TemplateView> list(String channel) {
        String ch = channel(channel);
        Map<String, List<NotificationTemplate>> byId = new LinkedHashMap<>();
        for (NotificationTemplate t : templates.findByPk_ChannelOrderByPk_Id(ch)) {
            byId.computeIfAbsent(t.getPk().getId(), k -> new ArrayList<>()).add(t);
        }
        Map<String, Integer> order = catalogOrder();
        return byId.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, List<NotificationTemplate>>>comparingInt(
                                e -> order.getOrDefault(e.getKey(), Integer.MAX_VALUE))
                        .thenComparing(e -> e.getKey()))
                .map(e -> view(e.getKey(), ch, e.getValue()))
                .toList();
    }

    @Transactional(readOnly = true)
    public TemplateView get(String templateId, String channel) {
        String ch = channel(channel);
        List<NotificationTemplate> rows = templates.findByPk_IdAndPk_Channel(templateId, ch);
        if (rows.isEmpty()) throw new NotFoundException("NotificationTemplate", templateId + "/" + ch);
        return view(templateId, ch, rows);
    }

    public TemplateView update(String templateId, String locale, String channel, String title, String body,
                               UUID by, String byName) {
        String ch = channel(channel);
        String loc = locale(locale);
        List<NotificationTemplate> rows = templates.findByPk_IdAndPk_Channel(templateId, ch);
        if (rows.isEmpty()) throw new NotFoundException("NotificationTemplate", templateId + "/" + ch);
        String t = title == null ? null : title.trim();
        String b = body == null ? "" : body.trim();
        validate(ch, t, b, known(rows), required(rows, loc));

        NotificationTemplate row = rows.stream().filter(r -> loc.equals(r.getPk().getLocale())).findFirst().orElse(null);
        if (row == null) {
            row = NotificationTemplate.addedByAdmin(new NotificationTemplate.Pk(templateId, loc, ch), t, b, by, byName);
            templates.save(row);
            rows = new ArrayList<>(rows);
            rows.add(row);
        } else {
            row.edit(t, b, by, byName);
        }
        return view(templateId, ch, rows);
    }

    /** Вернуть системный текст; язык, добавленный админом, удаляется (отправка возьмёт ru). */
    public TemplateView reset(String templateId, String locale, String channel, UUID by, String byName) {
        String ch = channel(channel);
        String loc = locale(locale);
        List<NotificationTemplate> rows = new ArrayList<>(templates.findByPk_IdAndPk_Channel(templateId, ch));
        NotificationTemplate row = rows.stream().filter(r -> loc.equals(r.getPk().getLocale())).findFirst()
                .orElseThrow(() -> new NotFoundException("NotificationTemplate", templateId + "/" + loc + "/" + ch));
        if (row.isAdminCreated()) {
            templates.delete(row);
            rows.remove(row);
            if (rows.isEmpty()) throw new NotFoundException("NotificationTemplate", templateId + "/" + ch);
        } else {
            row.resetToDefault(by, byName);
        }
        return view(templateId, ch, rows);
    }

    /* ------------------------------------------------------------------ */

    /**
     * Проверка текста перед сохранением.
     *
     * @param known    переменные, которые код вообще подставляет в этот шаблон
     * @param required переменные, без которых сообщение теряет смысл
     */
    static void validate(String channel, String title, String body, Set<String> known, Set<String> required) {
        boolean push = "PUSH".equals(channel);
        if (push && (title == null || title.isBlank())) throw bad("Заголовок пуша не может быть пустым");
        if (body == null || body.isBlank()) throw bad("Текст не может быть пустым");
        int titleMax = push ? 120 : 500;
        int bodyMax = push ? 500 : 2000;
        if (title != null && title.length() > titleMax) throw bad("Заголовок длиннее " + titleMax + " символов");
        if (body.length() > bodyMax) throw bad("Текст длиннее " + bodyMax + " символов");

        String all = (title == null ? "" : title) + "\n" + body;
        if (PLACEHOLDER.matcher(all).replaceAll("").matches("(?s).*[{}].*")) {
            throw bad("Непарная фигурная скобка: переменная пишется как {boxTitle}");
        }
        Set<String> used = placeholders(all);
        Set<String> unknown = new TreeSet<>(used);
        unknown.removeAll(known);
        if (!unknown.isEmpty()) {
            throw bad("Неизвестные переменные: " + braces(unknown) + ". Доступны: " + braces(known));
        }
        Set<String> missing = new TreeSet<>(required);
        missing.removeAll(used);
        if (!missing.isEmpty()) {
            throw bad("Нельзя убирать обязательные переменные: " + braces(missing));
        }
    }

    static Set<String> placeholders(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** Все переменные шаблона: из системных текстов всех языков (и текущих — на случай старых правок). */
    private static Set<String> known(List<NotificationTemplate> rows) {
        Set<String> out = new LinkedHashSet<>();
        for (NotificationTemplate r : rows) {
            out.addAll(placeholders(r.systemTitle()));
            out.addAll(placeholders(r.systemBody()));
        }
        if (out.isEmpty()) {
            for (NotificationTemplate r : rows) {
                out.addAll(placeholders(r.getTitle()));
                out.addAll(placeholders(r.getBody()));
            }
        }
        return out;
    }

    /** Обязательные для языка: из его системного текста, иначе из русского. */
    private static Set<String> required(List<NotificationTemplate> rows, String locale) {
        NotificationTemplate base = rows.stream()
                .filter(r -> locale.equals(r.getPk().getLocale()) && r.systemBody() != null).findFirst()
                .or(() -> rows.stream().filter(r -> DEFAULT_LOCALE.equals(r.getPk().getLocale()) && r.systemBody() != null).findFirst())
                .or(() -> rows.stream().filter(r -> r.systemBody() != null).findFirst())
                .orElse(null);
        Set<String> out = new TreeSet<>();
        if (base == null) return out;
        out.addAll(placeholders(base.systemTitle()));
        out.addAll(placeholders(base.systemBody()));
        out.removeAll(OPTIONAL);
        return out;
    }

    private static TemplateView view(String templateId, String channel, List<NotificationTemplate> rows) {
        Map<String, NotificationTemplate> byLocale = new HashMap<>();
        rows.forEach(r -> byLocale.put(r.getPk().getLocale(), r));
        Set<String> known = known(rows);
        Set<String> requiredRu = required(rows, DEFAULT_LOCALE);
        List<Variable> variables = known.stream().map(v -> {
            String[] meta = VARIABLES.get(v);
            return new Variable(v, meta == null ? v : meta[0], meta == null ? v : meta[1], requiredRu.contains(v));
        }).toList();

        List<String> locales = new ArrayList<>(LOCALES);
        byLocale.keySet().stream().filter(l -> !locales.contains(l)).sorted().forEach(locales::add);
        List<LocaleText> texts = locales.stream().map(loc -> {
            NotificationTemplate r = byLocale.get(loc);
            List<String> req = List.copyOf(required(rows, loc));
            if (r == null) {
                return new LocaleText(loc, false, null, null, null, null, false, false, req, null, null, null);
            }
            return new LocaleText(loc, true, r.getTitle(), r.getBody(), r.systemTitle(), r.systemBody(),
                    r.customized(), r.isAdminCreated(), req, r.getUpdatedAt(), r.getUpdatedBy(), r.getUpdatedByName());
        }).toList();

        var type = NotificationCatalog.ofTemplate(templateId);
        return new TemplateView(templateId, channel,
                type.map(NotificationCatalog.Type::type).orElse(null),
                type.map(NotificationCatalog.Type::title).orElse(null),
                type.map(t -> t.audience().name()).orElse(null),
                type.map(NotificationCatalog.Type::hint).orElse(null),
                variables, texts);
    }

    private static Map<String, Integer> catalogOrder() {
        Map<String, Integer> out = new HashMap<>();
        int i = 0;
        for (NotificationCatalog.Type t : NotificationCatalog.TYPES) {
            for (String tpl : t.templates()) out.putIfAbsent(tpl, i++);
        }
        return out;
    }

    private static String channel(String channel) {
        String ch = channel == null || channel.isBlank() ? "PUSH" : channel.trim().toUpperCase();
        if (!List.of("PUSH", "SMS", "EMAIL").contains(ch)) throw bad("channel: PUSH, SMS или EMAIL");
        return ch;
    }

    private static String locale(String locale) {
        String loc = locale == null ? "" : locale.trim().toLowerCase();
        if (!LOCALES.contains(loc)) throw bad("Язык: ru, kz или en");
        return loc;
    }

    private static String braces(Set<String> vars) {
        return vars.stream().map(v -> "{" + v + "}").reduce((a, b) -> a + ", " + b).orElse("—");
    }

    private static FoodSaveException bad(String message) {
        return new FoodSaveException("BAD_REQUEST", message);
    }
}
