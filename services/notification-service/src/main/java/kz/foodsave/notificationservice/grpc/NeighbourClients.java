package kz.foodsave.notificationservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.geo.GeoServiceGrpc;
import kz.foodsave.proto.geo.ZoneSubscriber;
import kz.foodsave.proto.geo.ZoneSubscribersRequest;
import kz.foodsave.proto.user.GetUserRequest;
import kz.foodsave.proto.user.UserPreferencesResponse;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Соседи, без которых уведомление не собрать: настройки пользователя
 * (user-service) и подписчики зон «Уведомить меня» (geo-service).
 * Любой сбой здесь не должен терять уведомление — во входящие оно
 * попадает всё равно, решается только, слать ли пуш.
 */
@Component
public class NeighbourClients {

    private static final Logger log = LoggerFactory.getLogger(NeighbourClients.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    private final ManagedChannel userChannel;
    private final ManagedChannel geoChannel;
    private final ManagedChannel partnerChannel;
    private final ManagedChannel boxChannel;
    private final UserServiceGrpc.UserServiceBlockingStub users;
    private final GeoServiceGrpc.GeoServiceBlockingStub geo;
    private final kz.foodsave.proto.partner.PartnerServiceGrpc.PartnerServiceBlockingStub partners;
    private final kz.foodsave.proto.box.BoxServiceGrpc.BoxServiceBlockingStub boxes;

    public NeighbourClients(@Value("${foodsave.grpc.client.user:localhost:9082}") String userTarget,
                            @Value("${foodsave.grpc.client.geo:localhost:9083}") String geoTarget,
                            @Value("${foodsave.grpc.client.partner:localhost:9083}") String partnerTarget,
                            @Value("${foodsave.grpc.client.box:localhost:9086}") String boxTarget) {
        this.userChannel = ManagedChannelBuilder.forTarget(userTarget).usePlaintext().build();
        this.geoChannel = ManagedChannelBuilder.forTarget(geoTarget).usePlaintext().build();
        this.partnerChannel = ManagedChannelBuilder.forTarget(partnerTarget).usePlaintext().build();
        this.users = UserServiceGrpc.newBlockingStub(userChannel);
        this.geo = GeoServiceGrpc.newBlockingStub(geoChannel);
        this.partners = kz.foodsave.proto.partner.PartnerServiceGrpc.newBlockingStub(partnerChannel);
        this.boxChannel = ManagedChannelBuilder.forTarget(boxTarget).usePlaintext().build();
        this.boxes = kz.foodsave.proto.box.BoxServiceGrpc.newBlockingStub(boxChannel);
    }

    /** Что сейчас можно забронировать. Пусто — box-service не ответил. */
    public List<kz.foodsave.proto.box.LiveOffer> liveOffers() {
        try {
            return boxes.withDeadlineAfter(5, TimeUnit.SECONDS)
                    .listLiveOffers(kz.foodsave.proto.box.ListLiveOffersRequest.newBuilder().setLimit(1000).build())
                    .getOffersList();
        } catch (Exception e) {
            log.warn("live offers unavailable: {}", e.getMessage());
            return List.of();
        }
    }

    /** Владелец и активные сотрудники заведения. Пусто — partner-service не ответил. */
    public List<UUID> partnerMembers(String partnerId) {
        try {
            return partners.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getPartnerMembers(kz.foodsave.proto.partner.GetPartnerRequest.newBuilder().setId(partnerId).build())
                    .getKeycloakUserIdsList().stream().map(UUID::fromString).toList();
        } catch (Exception e) {
            log.warn("partner members for {} unavailable: {}", partnerId, e.getMessage());
            return List.of();
        }
    }

    /**
     * Имена и контакты по Keycloak-id одним запросом (ключ — keycloakId).
     * Пустая карта — user-service не ответил: список всё равно показываем.
     */
    public java.util.Map<String, kz.foodsave.proto.user.UserResponse> contacts(java.util.Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) return java.util.Map.of();
        try {
            var req = kz.foodsave.proto.user.GetUsersByIdsRequest.newBuilder();
            ids.forEach(id -> req.addUserIds(id.toString()));
            java.util.Map<String, kz.foodsave.proto.user.UserResponse> out = new java.util.HashMap<>();
            users.withDeadlineAfter(3, TimeUnit.SECONDS).getUsersByIds(req.build())
                    .getUsersList().forEach(u -> out.put(u.getKeycloakId(), u));
            return out;
        } catch (Exception e) {
            log.warn("user contacts lookup failed: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    /** Название заведения для текста оповещения. null — partner-service не ответил. */
    public String partnerName(String partnerId) {
        if (partnerId == null || partnerId.isBlank()) return null;
        try {
            String name = partners.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPartner(kz.foodsave.proto.partner.GetPartnerRequest.newBuilder().setId(partnerId).build())
                    .getName();
            return name == null || name.isBlank() ? null : name;
        } catch (Exception e) {
            log.debug("partner name for {} unavailable: {}", partnerId, e.getMessage());
            return null;
        }
    }

    /** Настройки уведомлений. Пусто — user-service не ответил. */
    public Optional<UserPreferencesResponse> preferences(UUID userId) {
        try {
            return Optional.of(users.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPreferences(GetUserRequest.newBuilder().setUserId(userId.toString()).build()));
        } catch (Exception e) {
            log.debug("preferences for {} unavailable: {}", userId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Можно ли слать пуш о заказе. Про заказ человек должен узнать всегда,
     * поэтому тихие часы здесь не действуют — только общий выключатель пушей.
     */
    public boolean transactionalPushAllowed(UUID userId) {
        return preferences(userId).map(UserPreferencesResponse::getPush).orElse(true);
    }

    /**
     * Пуш «Новый бокс рядом»: нужны включённые пуши, geoPush и не тихие часы.
     * Не смогли узнать настройки — не шлём: навязчивый пуш хуже пропущенного.
     */
    public boolean geoPushAllowed(UUID userId) {
        return preferences(userId)
                .map(p -> p.getPush() && p.getGeoPush() && !inQuietHours(p, LocalTime.now(KZ)))
                .orElse(false);
    }

    /**
     * Получатель маркетингового пуша: Keycloak-id (на него записаны устройства и
     * входящие) и его настройки (пусто — user-service не ответил).
     */
    public record Recipient(UUID userId, Optional<UserPreferencesResponse> prefs) {
        /** Можно ли слать пуш этого типа сейчас. Настройки неизвестны — нельзя. */
        public boolean allows(kz.foodsave.notificationservice.application.MarketingPolicy.Category category,
                              LocalTime now) {
            return kz.foodsave.notificationservice.application.MarketingPolicy.allowed(prefs, category, now, false);
        }

        public boolean allows(kz.foodsave.notificationservice.application.MarketingPolicy.Category category) {
            return allows(category, LocalTime.now(KZ));
        }
    }

    /**
     * Приводит любой id пользователя (внутренний users.id или Keycloak-id) к
     * Keycloak-id и отдаёт его настройки. user-service не ответил — id оставляем
     * как есть, пуш не шлём.
     */
    public Recipient marketingRecipient(UUID anyUserId) {
        return recipientOf(anyUserId, preferences(anyUserId));
    }

    public static Recipient recipientOf(UUID anyUserId, Optional<UserPreferencesResponse> prefs) {
        if (prefs.isEmpty()) return new Recipient(anyUserId, prefs);
        UUID keycloakId = anyUserId;
        try {
            if (!prefs.get().getKeycloakId().isBlank()) keycloakId = UUID.fromString(prefs.get().getKeycloakId());
        } catch (IllegalArgumentException ignored) {
            // оставляем исходный id
        }
        return new Recipient(keycloakId, prefs);
    }

    public static boolean inQuietHours(UserPreferencesResponse p, LocalTime now) {
        if (p.getQuietHoursStart().isBlank() || p.getQuietHoursEnd().isBlank()) return false;
        LocalTime start = LocalTime.parse(p.getQuietHoursStart());
        LocalTime end = LocalTime.parse(p.getQuietHoursEnd());
        if (start.equals(end)) return false;
        // 23:00–08:00 переходит через полночь.
        return start.isBefore(end)
                ? !now.isBefore(start) && now.isBefore(end)
                : !now.isBefore(start) || now.isBefore(end);
    }

    /**
     * Keycloak-id всех активных людей из user-service, страницами по 1000.
     * Пустой Optional — user-service не ответил: рассылка тогда идёт только
     * по устройствам, как раньше, а не в никуда.
     */
    public Optional<List<UUID>> activeUserIds() {
        List<UUID> out = new java.util.ArrayList<>();
        String after = "";
        try {
            while (true) {
                List<String> page = users.withDeadlineAfter(10, TimeUnit.SECONDS)
                        .listActiveUserIds(kz.foodsave.proto.user.ListActiveUserIdsRequest.newBuilder()
                                .setAfterKeycloakId(after).setLimit(1000).build())
                        .getUserIdsList();
                for (String id : page) out.add(UUID.fromString(id));
                if (page.size() < 1000) break;
                after = page.get(page.size() - 1);
            }
            return Optional.of(out);
        } catch (Exception e) {
            log.warn("active user ids unavailable: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** Кто добавил заведение в избранное — retention-канал сильнее общего гео-пуша. */
    public List<UUID> partnerFavoriters(String partnerId) {
        try {
            return users.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getPartnerFavoriters(kz.foodsave.proto.user.GetPartnerFavoritersRequest.newBuilder()
                            .setPartnerId(partnerId).build())
                    .getUserIdsList().stream().map(UUID::fromString).toList();
        } catch (Exception e) {
            log.warn("favoriters for partner {} unavailable: {}", partnerId, e.getMessage());
            return List.of();
        }
    }

    public List<ZoneSubscriber> zoneSubscribers(String partnerId) {
        try {
            return geo.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .findZoneSubscribers(ZoneSubscribersRequest.newBuilder().setPartnerId(partnerId).build())
                    .getSubscribersList();
        } catch (Exception e) {
            log.warn("zone subscribers for partner {} unavailable: {}", partnerId, e.getMessage());
            return List.of();
        }
    }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{userChannel, geoChannel, partnerChannel, boxChannel}) {
            try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
}
