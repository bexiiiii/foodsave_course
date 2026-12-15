package kz.foodsave.shared.security.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kz.foodsave.shared.security.SecurityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Журнал аудита для всех изменяющих запросов сотрудников (админка и кабинет заведения).
 * Явный аудит пишут не все действия; чтобы в журнале было всё, каждый POST/PUT/PATCH/DELETE
 * от вошедшего сотрудника становится строкой: кто, что (код из пути), над чем (id из пути),
 * с какими полями (тело запроса, пароли и токены скрыты) и чем закончилось.
 * Если код в этом запросе сам записал аудит ({@link AuditMarker}), общая строка не пишется.
 * Покупатели сюда не попадают: их действия видны в заказах и истории.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public class HttpAuditFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HttpAuditFilter.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    /** Роли покупателя и служебные роли Keycloak — по ним одним запрос в журнал не пишется. */
    private static final Set<String> NON_STAFF = Set.of("ROLE_CUSTOMER", "ROLE_USER",
            "ROLE_offline_access", "ROLE_uma_authorization");
    private static final Pattern ID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|\\d+");
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(pass|secret|token|credential|key|auth|private|cvv|card_?number|iban|cookie|session|signature).*"
                    + "|(?i)(otp|pin|pan|code|smsCode|pinCode)");
    /** Тела этих запросов не сохраняются вовсе: в них логины и ключи касс, интеграций, входа. */
    private static final Pattern NO_BODY_PATH = Pattern.compile(
            "(?i).*/(pos|integrations|credentials|auth|login|password|passwords|keys|tokens|impersonat[a-z]*|otp|sms)(/.*)?$");
    private static final int BODY_LIMIT = 16 * 1024;
    private static final int STORED_LIMIT = 4000;

    private final ObjectProvider<AuditSink> sinks;
    private final String service;

    public HttpAuditFilter(ObjectProvider<AuditSink> sinks,
                           @Value("${spring.application.name:unknown}") String service) {
        this.sinks = sinks;
        this.service = service;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !METHODS.contains(request.getMethod()) || !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean json = request.getContentType() != null
                && request.getContentType().toLowerCase(Locale.ROOT).contains("json");
        HttpServletRequest req = json ? new ContentCachingRequestWrapper(request, BODY_LIMIT) : request;
        AuditMarker.clear();
        try {
            chain.doFilter(req, response);
        } finally {
            try {
                if (!AuditMarker.marked()) record(req, response.getStatus());
            } catch (RuntimeException e) {
                log.warn("http audit failed for {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
            } finally {
                AuditMarker.clear();
            }
        }
    }

    private void record(HttpServletRequest req, int status) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || SecurityUtils.currentJwt().isEmpty()) return;
        String role = staffRole(auth);
        if (role == null || status == 401) return;

        String path = req.getRequestURI();
        List<String> names = new ArrayList<>();
        String resourceId = null;
        for (String seg : path.split("/")) {
            if (seg.isEmpty() || seg.equals("api") || seg.matches("v\\d+") || seg.equals("admin")) continue;
            if (ID.matcher(seg).matches()) { resourceId = seg; continue; }
            names.add(seg);
        }
        if (names.isEmpty()) return;
        String action = action(req.getMethod(), names);
        String resourceType = singular(names.get(0)).toUpperCase(Locale.ROOT).replace('-', '_');
        boolean ok = status < 400;

        AuditSink sink = sinks.getIfAvailable();
        if (sink == null) return;
        sink.record(new AuditSink.AuditEntry(
                SecurityUtils.currentKeycloakId().orElse(null), role, action, resourceType, resourceId,
                ok, ok ? null : "HTTP " + status,
                null, NO_BODY_PATH.matcher(path).matches() ? null : body(req), req.getMethod() + " " + path + " → " + status,
                service, null, Instant.now().toString()));
    }

    /** PARTNERS_MENU_ITEMS_CREATE, PARTNERS_APPROVE, BOXES_UPDATE, ... */
    static String action(String method, List<String> names) {
        String base = String.join("_", names).toUpperCase(Locale.ROOT).replace('-', '_');
        return switch (method) {
            case "PUT", "PATCH" -> base + "_UPDATE";
            case "DELETE" -> base + "_DELETE";
            default -> names.get(names.size() - 1).endsWith("s") ? base + "_CREATE" : base;
        };
    }

    private static String singular(String s) {
        return s.endsWith("ies") ? s.substring(0, s.length() - 3) + "y"
                : s.endsWith("s") && s.length() > 3 ? s.substring(0, s.length() - 1) : s;
    }

    private static String staffRole(Authentication auth) {
        String best = null;
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String a = ga.getAuthority();
            if (!a.startsWith("ROLE_") || NON_STAFF.contains(a) || a.startsWith("ROLE_default-roles")) continue;
            String r = a.substring(5);
            if (r.equals("SUPER_ADMIN")) return r;
            if (best == null || r.equals("ADMIN")) best = r;
        }
        return best;
    }

    /** Тело запроса как JSON-объект полей; секреты заменены на «***», длинное обрезано. */
    private static String body(HttpServletRequest req) {
        if (!(req instanceof ContentCachingRequestWrapper w)) return null;
        byte[] bytes = w.getContentAsByteArray();
        if (bytes.length == 0) return null;
        try {
            JsonNode node = JSON.readTree(new String(bytes, StandardCharsets.UTF_8));
            mask(node);
            if (!node.isObject()) {
                ObjectNode wrap = JSON.createObjectNode();
                wrap.set("items", node);
                node = wrap;
            }
            String s = JSON.writeValueAsString(node);
            if (s.length() <= STORED_LIMIT) return s;
            ObjectNode cut = JSON.createObjectNode();
            cut.put("body", s.substring(0, STORED_LIMIT) + "…");
            return JSON.writeValueAsString(cut);
        } catch (Exception e) {
            return null;
        }
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode o) {
            Iterator<Map.Entry<String, JsonNode>> it = o.fields();
            List<String> secret = new ArrayList<>();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (SECRET_KEY.matcher(e.getKey()).matches()) secret.add(e.getKey());
                else if (e.getValue().isTextual() && e.getValue().asText().trim().startsWith("{")) secret.add(e.getKey());
                else mask(e.getValue());
            }
            secret.forEach(k -> o.put(k, "***"));
        } else if (node != null && node.isArray()) {
            node.forEach(HttpAuditFilter::mask);
        }
    }
}
