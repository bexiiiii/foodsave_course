package kz.foodsave.authservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.user.EnsureUserRequest;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Заводит профиль в user-service сразу после входа.
 *
 * <p>Раньше на это полагались лениво: user-service пытался создать запись
 * из claim'ов JWT при первом обращении. Срабатывало не всегда, и человек
 * с валидным токеном получал 404 на «Личную информацию» и настройках —
 * аккаунт в Keycloak есть, профиля нет. Теперь профиль создаётся явно.</p>
 *
 * <p>Вызов идемпотентен ({@code ensureUser} — get-or-create) и не должен
 * ломать вход: если user-service недоступен, логиним и пишем предупреждение.</p>
 */
@Component
public class UserProvisioningClient {

    private static final Logger log = LoggerFactory.getLogger(UserProvisioningClient.class);

    private final String target;
    private ManagedChannel channel;
    private UserServiceGrpc.UserServiceBlockingStub stub;

    public UserProvisioningClient(@Value("${foodsave.grpc.client.user:localhost:9082}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = UserServiceGrpc.newBlockingStub(channel);
    }

    /** Первый вызов после старта поднимает соединение, поэтому дедлайн не должен быть впритык. */
    private static final int DEADLINE_SECONDS = 6;

    public boolean ensure(String keycloakId, String phone, String email, String locale) {
        return ensure(keycloakId, phone, email, locale, null, null);
    }

    /**
     * @return {@code true}, если профиль точно заведён. При {@code false} звонивший
     *         не должен считать данные доставленными: телефон и имя в user-service
     *         не попали, и восстановить их из JWT нельзя — номера в токене нет.
     */
    public boolean ensure(String keycloakId, String phone, String email, String locale,
                          String firstName, String lastName) {
        return ensure(keycloakId, phone, email, locale, firstName, lastName, false);
    }

    /** Отмена удаления профиля при входе в течение 30 дней. {@code false} — не подтверждено. */
    public boolean restoreDeleted(String keycloakId, String email) {
        return ensure(keycloakId, null, email, "ru", null, null, true);
    }

    private boolean ensure(String keycloakId, String phone, String email, String locale,
                           String firstName, String lastName, boolean restoreDeleted) {
        EnsureUserRequest request = EnsureUserRequest.newBuilder()
                .setRestoreDeleted(restoreDeleted)
                .setKeycloakId(keycloakId)
                .setPhone(phone == null ? "" : phone)
                .setEmail(email == null ? "" : email)
                .setLocale(locale == null || locale.isBlank() ? "ru" : locale)
                .setFirstName(firstName == null ? "" : firstName)
                .setLastName(lastName == null ? "" : lastName)
                .build();

        // Две попытки: первый вызов после рестарта тратит время на резолв имени и
        // установку соединения и укладывался в дедлайн не всегда. Профиль тогда
        // создавался лениво из claim'ов JWT — без телефона, которого в токене нет.
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS).ensureUser(request);
                return true;
            } catch (Exception e) {
                log.warn("user profile provisioning attempt {} failed for {}: {}",
                        attempt, keycloakId, e.getMessage());
            }
        }
        return false;
    }

    /** Помечает профиль удалённым. {@code false} — user-service не подтвердил. */
    public boolean deleteProfile(String keycloakId) {
        try {
            stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .deleteUser(kz.foodsave.proto.user.GetUserRequest.newBuilder().setUserId(keycloakId).build());
            return true;
        } catch (io.grpc.StatusRuntimeException e) {
            // Профиля нет — удалять нечего, это не ошибка.
            if (e.getStatus().getCode() == io.grpc.Status.Code.NOT_FOUND) return true;
            log.warn("profile delete failed for {}: {}", keycloakId, e.getStatus());
            return false;
        } catch (Exception e) {
            log.warn("profile delete failed for {}: {}", keycloakId, e.getMessage());
            return false;
        }
    }

    /** Возвращает email (он же keycloak username) по номеру телефона, если такой профиль есть. */
    public java.util.Optional<String> emailByPhone(String phone) {
        if (phone == null || phone.isBlank()) return java.util.Optional.empty();
        try {
            kz.foodsave.proto.user.UserResponse user = stub.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUserByPhone(kz.foodsave.proto.user.GetUserByPhoneRequest.newBuilder()
                            .setPhone(phone.trim()).build());
            String email = user.getEmail();
            return email == null || email.isBlank() ? java.util.Optional.empty() : java.util.Optional.of(email);
        } catch (Exception e) {
            return java.util.Optional.empty();
        }
    }

    @PreDestroy
    void shutdown() {
        if (channel == null) return;
        try {
            channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
