package kz.foodsave.shared.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;

public final class SecurityUtils {

    private SecurityUtils() {}

    public static Optional<Jwt> currentJwt() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof JwtAuthenticationToken jat) {
            return Optional.of(jat.getToken());
        }
        return Optional.empty();
    }

    public static Optional<String> currentKeycloakId() {
        return currentJwt().map(Jwt::getSubject);
    }

    public static Optional<String> currentFoodsaveId() {
        return currentJwt().map(j -> j.getClaimAsString("foodsave_id"));
    }

    public static Optional<String> currentPartnerId() {
        return currentJwt().map(j -> j.getClaimAsString("partner_id"));
    }

    public static Optional<String> currentLocale() {
        return currentJwt().map(j -> j.getClaimAsString("locale"));
    }

    public static boolean hasRole(String role) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) return false;
        return a.getAuthorities().stream()
                .anyMatch(ga -> ga.getAuthority().equals("ROLE_" + role));
    }
}
