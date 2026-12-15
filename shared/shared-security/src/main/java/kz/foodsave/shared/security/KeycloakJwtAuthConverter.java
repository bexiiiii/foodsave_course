package kz.foodsave.shared.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Component
public class KeycloakJwtAuthConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private static final String REALM_ACCESS = "realm_access";
    private static final String ROLES = "roles";

    private final JwtGrantedAuthoritiesConverter delegate = new JwtGrantedAuthoritiesConverter();

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Set<GrantedAuthority> authorities = Stream
                .concat(delegate.convert(jwt).stream(), extractRealmRoles(jwt).stream())
                .collect(Collectors.toSet());
        String principalName = principalClaim(jwt);
        return new JwtAuthenticationToken(jwt, authorities, principalName);
    }

    @SuppressWarnings("unchecked")
    private Collection<GrantedAuthority> extractRealmRoles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaim(REALM_ACCESS);
        if (realmAccess == null) return Set.of();
        Object rolesObj = realmAccess.get(ROLES);
        if (!(rolesObj instanceof List<?> roles)) return Set.of();
        Set<GrantedAuthority> result = new HashSet<>();
        for (Object r : roles) {
            result.add(new SimpleGrantedAuthority("ROLE_" + r.toString()));
        }
        return result;
    }

    private String principalClaim(Jwt jwt) {
        String fsId = jwt.getClaimAsString("foodsave_id");
        return fsId != null ? fsId : jwt.getSubject();
    }
}
