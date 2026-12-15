package kz.foodsave.userservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.auth.AdminUpdateCustomerAccountRequest;
import kz.foodsave.proto.auth.AuthServiceGrpc;
import kz.foodsave.proto.auth.PartnerPersonResult;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Данные входа покупателя живут в Keycloak (логин — телефон или email), профиль — здесь.
 * Админская правка контактов сначала идёт в auth-service, и только если Keycloak её принял,
 * сохраняется в профиле: иначе человек входил бы по одному номеру, а видели бы мы другой.
 */
@Component
public class AuthAccountClient {

    private static final long DEADLINE_SECONDS = 15;

    private final String target;
    private ManagedChannel channel;
    private AuthServiceGrpc.AuthServiceBlockingStub stub;

    public AuthAccountClient(@Value("${foodsave.grpc.client.auth:localhost:9081}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        stub = AuthServiceGrpc.newBlockingStub(channel);
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        if (channel != null) channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
    }

    /** Пустое поле — не менять. Отказ Keycloak превращается в понятную ошибку API. */
    public void updateCustomer(String keycloakId, String firstName, String lastName,
                               String email, String phone, String previousPhone) {
        PartnerPersonResult r;
        try {
            r = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .adminUpdateCustomerAccount(AdminUpdateCustomerAccountRequest.newBuilder()
                            .setUserId(keycloakId)
                            .setFirstName(nz(firstName)).setLastName(nz(lastName))
                            .setEmail(nz(email)).setPhone(nz(phone))
                            .setPreviousPhone(nz(previousPhone))
                            .build());
        } catch (StatusRuntimeException e) {
            throw new FoodSaveException("AUTH_UNAVAILABLE",
                    "Сервис входа недоступен — контакты не изменены, попробуйте ещё раз");
        }
        if (r.getOk()) return;
        String message = r.getMessage().isBlank() ? "Не удалось изменить данные входа" : r.getMessage();
        switch (r.getCode()) {
            case "ACCOUNT_EXISTS", "PROTECTED_ACCOUNT" -> throw new ConflictException(r.getCode(), message);
            case "USER_NOT_FOUND" -> throw new FoodSaveException("LOGIN_NOT_FOUND", message);
            default -> throw new FoodSaveException(r.getCode().isBlank() ? "UPDATE_REJECTED" : r.getCode(), message);
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
