package kz.foodsave.authservice.impersonation;

import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.application.KeycloakTokenService;
import kz.foodsave.authservice.grpc.PartnerDirectoryClient;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImpersonationServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-29T10:00:00Z");
    private static final UUID PARTNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String OWNER = "22222222-2222-2222-2222-222222222222";
    private static final String ADMIN = "33333333-3333-3333-3333-333333333333";

    private final Map<String, String> values = new HashMap<>();
    private final Map<String, Duration> ttls = new HashMap<>();
    private final Map<String, List<String>> lists = new HashMap<>();
    private KeycloakTokenService keycloak;
    private PartnerDirectoryClient partners;
    private ImpersonationService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        keycloak = mock(KeycloakTokenService.class);
        partners = mock(PartnerDirectoryClient.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(redis.opsForList()).thenReturn(listOps);
        org.mockito.Mockito.doAnswer(i -> {
            values.put(i.getArgument(0), i.getArgument(1));
            ttls.put(i.getArgument(0), i.getArgument(2));
            return null;
        }).when(ops).set(anyString(), anyString(), org.mockito.ArgumentMatchers.any(Duration.class));
        when(listOps.leftPush(anyString(), anyString())).thenAnswer(i -> {
            List<String> l = lists.computeIfAbsent(i.getArgument(0), k -> new ArrayList<>());
            l.addFirst(i.getArgument(1));
            return (long) l.size();
        });
        when(listOps.range(anyString(), anyLong(), anyLong())).thenAnswer(i -> {
            List<String> l = lists.getOrDefault(i.getArgument(0, String.class), List.of());
            int end = (int) Math.min(l.size(), i.getArgument(2, Long.class) + 1);
            return new ArrayList<>(l.subList(0, end));
        });
        when(partners.find(PARTNER)).thenReturn(Optional.of(
                new PartnerDirectoryClient.PartnerOwner(PARTNER, "Кофейня", OWNER)));
        service = new ImpersonationService(keycloak, partners, redis, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String jwt(String claimsJson) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(claimsJson.getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    private static final String SUPPORT = "44444444-4444-4444-4444-444444444444";

    private void tokenWith(String claimsJson) {
        when(keycloak.ensureSupportAccount(PARTNER.toString(), "Кофейня")).thenReturn(SUPPORT);
        when(keycloak.issueImpersonationSession(SUPPORT))
                .thenReturn(new OtpDtos.TokenResponse(jwt(claimsJson), "refresh-1", "Bearer", 900));
    }

    @Test
    void startGivesAFullSessionUnderTheSupportAccountAndWritesAudit() {
        long exp = NOW.plusSeconds(900).getEpochSecond();
        tokenWith("{\"jti\":\"abc\",\"exp\":" + exp + ",\"scope\":\"openid offline_access\"}");

        ImpersonationService.Grant grant = service.start(ADMIN, "admin@foodsave.kz", PARTNER, "Проверка жалобы", "10.0.0.1");

        assertThat(grant.readOnly()).isFalse();
        assertThat(grant.refreshToken()).isEqualTo("refresh-1");
        assertThat(grant.accountId()).isEqualTo(SUPPORT);
        assertThat(grant.impersonatedBy()).isEqualTo(ADMIN);
        assertThat(grant.expiresAt()).isEqualTo(Instant.ofEpochSecond(exp));
        // Полный доступ: отметки «только чтение» для шлюза нет.
        assertThat(values).isEmpty();

        List<ImpersonationService.LogEntry> log = service.log(PARTNER, 10);
        assertThat(log).hasSize(1);
        assertThat(log.getFirst().adminId()).isEqualTo(ADMIN);
        assertThat(log.getFirst().ownerUserId()).isEqualTo(SUPPORT);
        assertThat(log.getFirst().reason()).isEqualTo("Проверка жалобы");
        assertThat(log.getFirst().ip()).isEqualTo("10.0.0.1");
        assertThat(service.log(null, 10)).hasSize(1);
    }

    @Test
    void worksForAVenueWithoutAnOwnerAccount() {
        when(partners.find(PARTNER)).thenReturn(Optional.of(new PartnerDirectoryClient.PartnerOwner(PARTNER, "Кофейня", null)));
        tokenWith("{\"exp\":" + NOW.plusSeconds(900).getEpochSecond() + "}");

        assertThat(service.start(ADMIN, null, PARTNER, "Проверка", "10.0.0.1").accountId()).isEqualTo(SUPPORT);
    }

    @Test
    void unknownPartnerIsNotFound() {
        UUID other = UUID.randomUUID();
        when(partners.find(other)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.start(ADMIN, null, other, "Проверка", "10.0.0.1"))
                .isInstanceOf(NotFoundException.class);
        verify(keycloak, never()).issueImpersonationSession(anyString());
    }
}
