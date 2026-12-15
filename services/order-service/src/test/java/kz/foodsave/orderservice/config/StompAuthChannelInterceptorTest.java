package kz.foodsave.orderservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.security.Principal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Кто может подписаться на какой топик /ws/orders. */
class StompAuthChannelInterceptorTest {

    private static Principal user(String... roles) {
        return new UsernamePasswordAuthenticationToken("u", null,
                java.util.Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    @Test
    void adminTopicOnlyForAdmins() {
        assertThat(StompAuthChannelInterceptor.maySubscribe("/topic/admin/orders", user("ADMIN"))).isTrue();
        assertThat(StompAuthChannelInterceptor.maySubscribe("/topic/admin/orders", user("SUPER_ADMIN"))).isTrue();
        assertThat(StompAuthChannelInterceptor.maySubscribe("/topic/admin/orders", user("SUPPORT_MANAGER"))).isTrue();
        assertThat(StompAuthChannelInterceptor.maySubscribe("/topic/admin/orders", user("PARTNER"))).isFalse();
        assertThat(StompAuthChannelInterceptor.maySubscribe("/topic/admin/orders", null)).isFalse();
    }

    @Test
    void partnerTopicStillOpenToAuthenticatedUsers() {
        assertThat(StompAuthChannelInterceptor.maySubscribe(
                "/topic/partner/7b1c0c9e-0000-0000-0000-000000000000/orders", user("PARTNER"))).isTrue();
    }

    @Test
    void wildcardSubscriptionsCannotLeakAdminTopic() {
        for (String dest : List.of("/topic/**", "/topic/*/orders", "/topic/{x}/orders", "/topic/partner/../admin/orders")) {
            assertThat(StompAuthChannelInterceptor.maySubscribe(dest, user("PARTNER"))).as(dest).isFalse();
        }
    }
}
