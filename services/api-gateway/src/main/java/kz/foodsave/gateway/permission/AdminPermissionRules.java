package kz.foodsave.gateway.permission;

import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Таблица «метод + путь → право» из application.yml, скомпилированная один раз.
 * Порядок важен: побеждает первое совпадение, поэтому частные пути пишутся выше общих.
 */
public final class AdminPermissionRules {

    private final List<Compiled> rules;

    public AdminPermissionRules(List<AdminPermissionProperties.Rule> source) {
        List<Compiled> compiled = new ArrayList<>();
        for (AdminPermissionProperties.Rule r : source) {
            if (r.pattern() == null || r.permission() == null || r.permission().isBlank()) {
                throw new IllegalArgumentException("Admin permission rule needs pattern and permission: " + r);
            }
            compiled.add(new Compiled(methods(r.method()), segments(r.pattern()), r.permission().trim(), r.pattern()));
        }
        this.rules = List.copyOf(compiled);
    }

    public int size() {
        return rules.size();
    }

    /** Право для запроса или пусто, если путь в таблице не описан. */
    public Optional<String> permissionFor(HttpMethod method, String path) {
        String m = method == null ? "" : method.name();
        String[] actual = segments(path);
        for (Compiled c : rules) {
            if (c.methods() != null && !c.methods().contains(m)) continue;
            if (matches(c.segments(), 0, actual, 0)) return Optional.of(c.permission());
        }
        return Optional.empty();
    }

    /** null = любой метод. GET покрывает и HEAD. */
    private static Set<String> methods(String method) {
        if (method == null || method.isBlank() || method.trim().equals("*")) return null;
        Set<String> result = Arrays.stream(method.split(","))
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        if (result.contains("GET")) {
            result = new java.util.HashSet<>(result);
            result.add("HEAD");
        }
        return Set.copyOf(result);
    }

    static String[] segments(String path) {
        return Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    static boolean matches(String[] pattern, int pi, String[] path, int si) {
        while (pi < pattern.length) {
            String p = pattern[pi];
            if (p.equals("**")) {
                if (pi == pattern.length - 1) return true;
                for (int k = si; k <= path.length; k++) {
                    if (matches(pattern, pi + 1, path, k)) return true;
                }
                return false;
            }
            if (si >= path.length) return false;
            boolean wildcard = p.equals("*") || (p.startsWith("{") && p.endsWith("}"));
            if (!wildcard && !p.equals(path[si])) return false;
            pi++;
            si++;
        }
        return si == path.length;
    }

    private record Compiled(Set<String> methods, String[] segments, String permission, String pattern) {}
}
