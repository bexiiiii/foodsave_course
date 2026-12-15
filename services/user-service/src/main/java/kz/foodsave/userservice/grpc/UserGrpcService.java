package kz.foodsave.userservice.grpc;

import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.proto.user.EnsureUserRequest;
import kz.foodsave.proto.user.GetPartnerFavoritersRequest;
import kz.foodsave.proto.user.GetUserRequest;
import kz.foodsave.proto.user.GetUsersByIdsRequest;
import kz.foodsave.proto.user.ListActiveUserIdsRequest;
import kz.foodsave.proto.user.UpdateLocaleRequest;
import kz.foodsave.proto.user.UserIdsResponse;
import kz.foodsave.proto.user.UserPreferencesResponse;
import kz.foodsave.proto.user.UserResponse;
import kz.foodsave.proto.user.UserServiceGrpc;
import kz.foodsave.proto.user.UsersResponse;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.userservice.application.UserService;
import kz.foodsave.userservice.domain.NotificationPreferences;
import kz.foodsave.userservice.domain.NotificationPreferencesRepository;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserFavorite;
import kz.foodsave.userservice.domain.UserFavoriteRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Component
public class UserGrpcService extends UserServiceGrpc.UserServiceImplBase {

    private final UserService users;
    private final NotificationPreferencesRepository notificationPrefs;
    private final kz.foodsave.userservice.application.GdprService gdpr;
    private final UserFavoriteRepository favorites;
    private final kz.foodsave.userservice.domain.UserAccountRepository accounts;

    public UserGrpcService(UserService users, NotificationPreferencesRepository notificationPrefs,
                           kz.foodsave.userservice.application.GdprService gdpr,
                           UserFavoriteRepository favorites,
                           kz.foodsave.userservice.domain.UserAccountRepository accounts) {
        this.users = users;
        this.notificationPrefs = notificationPrefs;
        this.gdpr = gdpr;
        this.favorites = favorites;
        this.accounts = accounts;
    }

    @Override
    @Transactional(readOnly = true)
    public void listActiveUserIds(ListActiveUserIdsRequest req, StreamObserver<UserIdsResponse> obs) {
        try {
            String after = req.getAfterKeycloakId().isBlank() ? null
                    : UUID.fromString(req.getAfterKeycloakId()).toString();
            int limit = req.getLimit() <= 0 ? 1000 : Math.min(req.getLimit(), 5000);
            UserIdsResponse.Builder b = UserIdsResponse.newBuilder();
            accounts.activeKeycloakIdsAfter(after, limit).forEach(id -> b.addUserIds(id.toString()));
            obs.onNext(b.build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription("invalid after_keycloak_id").asRuntimeException());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public void getPartnerFavoriters(GetPartnerFavoritersRequest req, StreamObserver<UserIdsResponse> obs) {
        UUID partnerId = UUID.fromString(req.getPartnerId());
        UserIdsResponse.Builder b = UserIdsResponse.newBuilder();
        // Отдаём Keycloak-id: на него записаны устройства и входящие.
        favorites.favoriterKeycloakIds(UserFavorite.TargetType.PARTNER, partnerId)
                .forEach(id -> b.addUserIds(id.toString()));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void deleteUser(GetUserRequest req, StreamObserver<UserResponse> obs) {
        try {
            UserAccount u = resolve(req.getUserId());
            obs.onNext(toProto(gdpr.softDelete(u.getKeycloakId())));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription("invalid user_id").asRuntimeException());
        }
    }

    /**
     * Соседние сервисы знают покупателя по id из токена (keycloak), а не по
     * внутреннему id — заказы, уведомления, лояльность хранят именно его.
     * Раньше GetUser искал только по внутреннему и на такие вызовы отвечал
     * NOT_FOUND, поэтому контакты покупателя в карточке заказа были пустыми.
     */
    private UserAccount resolve(String rawId) {
        UUID id = UUID.fromString(rawId);
        List<UserAccount> found = users.byIds(List.of(id));
        if (found.isEmpty()) throw new NotFoundException("User", rawId);
        return found.get(0);
    }

    @Override
    @Transactional(readOnly = true)
    public void getUser(GetUserRequest req, StreamObserver<UserResponse> obs) {
        try {
            UserAccount u = resolve(req.getUserId());
            obs.onNext(toProto(u));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription("invalid user_id").asRuntimeException());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public void getUsersByIds(GetUsersByIdsRequest req, StreamObserver<UsersResponse> obs) {
        List<UUID> ids = req.getUserIdsList().stream().map(UUID::fromString).toList();
        UsersResponse.Builder b = UsersResponse.newBuilder();
        users.byIds(ids).forEach(u -> b.addUsers(toProto(u)));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void updateUserLocale(UpdateLocaleRequest req, StreamObserver<UserResponse> obs) {
        try {
            UserAccount u = users.byId(UUID.fromString(req.getUserId()));
            u.setLocale(req.getLocale());
            obs.onNext(toProto(u));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void getUserByPhone(kz.foodsave.proto.user.GetUserByPhoneRequest req,
                               StreamObserver<UserResponse> obs) {
        users.byPhone(req.getPhone())
                .ifPresentOrElse(
                        u -> { obs.onNext(toProto(u)); obs.onCompleted(); },
                        () -> obs.onError(Status.NOT_FOUND
                                .withDescription("user not found by phone").asRuntimeException()));
    }

    @Override
    public void ensureUser(EnsureUserRequest req, StreamObserver<UserResponse> obs) {
        UserAccount u = users.ensureUser(
                UUID.fromString(req.getKeycloakId()),
                emptyToNull(req.getPhone()),
                emptyToNull(req.getEmail()),
                emptyToNull(req.getLocale()),
                emptyToNull(req.getFirstName()),
                emptyToNull(req.getLastName()),
                req.getRestoreDeleted());
        obs.onNext(toProto(u));
        obs.onCompleted();
    }

    @Override
    @Transactional(readOnly = true)
    public void getPreferences(GetUserRequest req, StreamObserver<UserPreferencesResponse> obs) {
        try {
            UserAccount u = resolve(req.getUserId());
            UserPreferencesResponse.Builder b = UserPreferencesResponse.newBuilder()
                    .setUserId(u.getId().toString())
                    .setKeycloakId(u.getKeycloakId().toString())
                    .addAllDietary(List.of(u.getDietaryPreferences()))
                    .addAllCategories(List.of(u.getFavoriteCategories()))
                    .setMaxDistanceM(u.getMaxDistanceMeters() == null ? 0 : u.getMaxDistanceMeters());
            if (u.getLastLatitude() != null && u.getLastLongitude() != null) {
                b.setHasLocation(true)
                        .setLatitude(u.getLastLatitude().doubleValue())
                        .setLongitude(u.getLastLongitude().doubleValue());
            }
            // Настроек ещё не сохраняли — значения по умолчанию из сущности,
            // строку в базе при этом не создаём: это чтение.
            NotificationPreferences p = notificationPrefs.findById(u.getId())
                    .orElseGet(() -> new NotificationPreferences(u.getId()));
            b.setPush(p.isPushEnabled())
                    .setSms(p.isSmsEnabled())
                    .setEmail(p.isEmailEnabled())
                    .setGeoPush(p.isGeoPushEnabled())
                    .setMarketing(p.legacyMarketing())
                    .setFavoritesPush(p.isFavoritesPushEnabled())
                    .setPromoPush(p.isPromoPushEnabled())
                    .setTypeSettings(true)
                    .setQuietHoursStart(hhmm(p.getQuietHoursStart()))
                    .setQuietHoursEnd(hhmm(p.getQuietHoursEnd()));
            obs.onNext(b.build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription("invalid user_id").asRuntimeException());
        }
    }

    private static String hhmm(java.time.LocalTime t) {
        return t == null ? "" : t.toString().substring(0, 5);
    }

    private static String emptyToNull(String s) { return (s == null || s.isEmpty()) ? null : s; }

    private static UserResponse toProto(UserAccount u) {
        UserResponse.Builder b = UserResponse.newBuilder()
                .setId(u.getId().toString())
                .setKeycloakId(u.getKeycloakId().toString())
                .setFoodsaveId(u.getFoodsaveId() == null ? "" : u.getFoodsaveId())
                .setPhone(u.getPhone() == null ? "" : u.getPhone())
                .setEmail(u.getEmail() == null ? "" : u.getEmail())
                .setLocale(u.getLocale() == null ? "" : u.getLocale())
                .setFirstName(u.getFirstName() == null ? "" : u.getFirstName())
                .setLastName(u.getLastName() == null ? "" : u.getLastName())
                .setAvatarUrl(u.getAvatarUrl() == null ? "" : u.getAvatarUrl())
                .setIsActive(u.isActive())
                // Заблокированный админом бессрочно тоже не бронирует; удалённые — как раньше.
                .setBookingAllowed(!u.isBlocked() && (u.getRestrictedUntil() == null
                        || !u.getRestrictedUntil().isAfter(java.time.Instant.now())));
        if (u.getCreatedAt() != null) {
            b.setCreatedAt(Timestamp.newBuilder()
                    .setSeconds(u.getCreatedAt().getEpochSecond())
                    .setNanos(u.getCreatedAt().getNano())
                    .build());
        }
        if (u.getRestrictedUntil() != null) {
            b.setRestrictedUntil(Timestamp.newBuilder()
                    .setSeconds(u.getRestrictedUntil().getEpochSecond())
                    .setNanos(u.getRestrictedUntil().getNano())
                    .build());
        }
        return b.build();
    }
}
