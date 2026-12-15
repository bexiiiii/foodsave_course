package kz.foodsave.boxservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.user.GetUserRequest;
import kz.foodsave.proto.user.UserPreferencesResponse;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Предпочтения покупателя (экран «Предпочтения») и его сохранённая точка.
 * Сбой user-service не должен ломать ленту — тогда выдача просто без
 * персонализации.
 */
@Component
public class UserPrefsClient {

    private static final Logger log = LoggerFactory.getLogger(UserPrefsClient.class);

    private final ManagedChannel channel;
    private final UserServiceGrpc.UserServiceBlockingStub stub;

    public UserPrefsClient(@Value("${foodsave.grpc.client.user:localhost:9082}") String target) {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = UserServiceGrpc.newBlockingStub(channel);
    }

    public Optional<UserPreferencesResponse> of(String userId) {
        if (userId == null || userId.isBlank()) return Optional.empty();
        try {
            return Optional.of(stub.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPreferences(GetUserRequest.newBuilder().setUserId(userId).build()));
        } catch (Exception e) {
            log.debug("preferences for {} unavailable: {}", userId, e.getMessage());
            return Optional.empty();
        }
    }

    @PreDestroy
    void shutdown() {
        try { channel.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
