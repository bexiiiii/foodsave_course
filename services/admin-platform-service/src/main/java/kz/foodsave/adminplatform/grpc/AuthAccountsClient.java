package kz.foodsave.adminplatform.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.auth.AdminCreateAdminAccountRequest;
import kz.foodsave.proto.auth.AdminSetEnabledRequest;
import kz.foodsave.proto.auth.AuthServiceGrpc;
import kz.foodsave.proto.auth.PartnerPersonResult;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Аккаунты администраторов в Keycloak — через auth-service по gRPC.
 * Пароль проходит транзитом и здесь нигде не сохраняется и не логируется.
 */
@Component
public class AuthAccountsClient {

    private static final long DEADLINE_SECONDS = 15;

    private final String target;
    private ManagedChannel channel;
    private AuthServiceGrpc.AuthServiceBlockingStub stub;

    public AuthAccountsClient(@Value("${foodsave.grpc.client.auth:localhost:9081}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        stub = AuthServiceGrpc.newBlockingStub(channel);
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        if (channel != null) channel.shutdown().awaitTermination(3, TimeUnit.SECONDS);
    }

    /** Новый включённый аккаунт с ролью ADMIN; возвращает Keycloak id. */
    public UUID createAdmin(String firstName, String lastName, String email, String phone, String password) {
        PartnerPersonResult r;
        try {
            r = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminCreateAdminAccount(AdminCreateAdminAccountRequest.newBuilder()
                            .setFirstName(nz(firstName)).setLastName(nz(lastName))
                            .setEmail(nz(email)).setPhone(nz(phone)).setPassword(nz(password)).build());
        } catch (StatusRuntimeException e) {
            throw unavailable();
        }
        check(r);
        return UUID.fromString(r.getPerson().getUserId());
    }

    /** Выключить/включить вход (false — ещё и завершить сессии). */
    public void setEnabled(UUID userId, boolean enabled) {
        PartnerPersonResult r;
        try {
            r = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminSetAdminEnabled(AdminSetEnabledRequest.newBuilder()
                            .setUserId(userId.toString()).setEnabled(enabled).build());
        } catch (StatusRuntimeException e) {
            throw unavailable();
        }
        check(r);
    }

    private static void check(PartnerPersonResult r) {
        if (r.getOk()) return;
        String msg = r.getMessage().isBlank() ? "Не удалось изменить аккаунт" : r.getMessage();
        if ("ACCOUNT_EXISTS".equals(r.getCode())) throw new ConflictException("ACCOUNT_EXISTS", msg);
        throw new FoodSaveException(r.getCode().isBlank() ? "FAILED" : r.getCode(), msg);
    }

    private static FoodSaveException unavailable() {
        return new FoodSaveException("AUTH_UNAVAILABLE", "Сервис аккаунтов недоступен, попробуйте ещё раз");
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
