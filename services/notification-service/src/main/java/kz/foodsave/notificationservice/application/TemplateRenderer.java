package kz.foodsave.notificationservice.application;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TemplateRenderer {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}");

    private TemplateRenderer() {}

    public static String render(String template, Map<String, String> params) {
        if (template == null) return null;
        if (params == null || params.isEmpty()) return template;
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1);
            String value = params.getOrDefault(key, "");
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        // Необязательный плейсхолдер (причина отмены, текст про возврат) схлопывается
        // в пустую строку и оставляет после себя двойные пробелы и хвост перед точкой.
        return sb.toString().replaceAll("[ \\t]{2,}", " ").trim();
    }
}
