package kz.foodsave.adminplatform.application.automation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/**
 * Настройки правила из action_config (JSON). Конструктор админки пишет сюда условия,
 * параметры триггера и список действий; колонки action_type / condition_* хранят первое
 * действие и первое условие для старых экранов.
 *
 * @param conditions    все условия должны выполниться
 * @param params        параметры триггера: windowDays, days, time (HH:mm), minReviews…
 * @param actions       действия по порядку; пусто — одно действие из колонки action_type
 * @param cooldownHours не срабатывать по тому же объекту чаще (по умолчанию 24 ч)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RuleConfig(List<Condition> conditions, Map<String, Object> params, List<Action> actions,
                         Integer cooldownHours, String note) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** op: GE, GT, LE, LT, EQ, NE. Значение — число или строка. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Condition(String field, String op, String value) {}

    /**
     * @param type     ActionType
     * @param title    заголовок сообщения (подстановки {partnerName}, {value}…)
     * @param text     текст сообщения
     * @param severity INFO / WARNING / CRITICAL — для «Входящих» админки
     * @param score    балл риска для RISK_FLAG
     * @param subject  CUSTOMER или PARTNER — на кого действие, если подходят оба
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Action(String type, String title, String text, String severity, Integer score, String subject) {}

    public static RuleConfig parse(String raw) {
        if (raw == null || raw.isBlank()) return empty();
        try {
            RuleConfig c = JSON.readValue(raw, RuleConfig.class);
            return c == null ? empty() : c;
        } catch (Exception e) {
            return new RuleConfig(List.of(), Map.of(), List.of(), null, raw);
        }
    }

    static RuleConfig empty() {
        return new RuleConfig(List.of(), Map.of(), List.of(), null, null);
    }

    public List<Condition> conditionsOrEmpty() {
        return conditions == null ? List.of() : conditions;
    }

    public List<Action> actionsOrEmpty() {
        return actions == null ? List.of() : actions;
    }

    public int cooldown() {
        return cooldownHours == null ? 24 : Math.max(0, cooldownHours);
    }

    public int intParam(String key, int def) {
        Object v = params == null ? null : params.get(key);
        if (v instanceof Number n) return n.intValue();
        try {
            return v == null ? def : Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public String strParam(String key, String def) {
        Object v = params == null ? null : params.get(key);
        return v == null || v.toString().isBlank() ? def : v.toString();
    }
}
