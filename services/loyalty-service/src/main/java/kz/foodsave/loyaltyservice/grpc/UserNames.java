package kz.foodsave.loyaltyservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.user.GetUsersByIdsRequest;
import kz.foodsave.proto.user.UserResponse;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Имена участников рейтинга. В loyalty хранится только id — без этого
 * клиента экран «Мои достижения» показывал вместо людей uuid.
 */
@Component
public class UserNames {

    private static final Logger log = LoggerFactory.getLogger(UserNames.class);

    public record Person(String displayName, String avatarUrl) {}

    private final ManagedChannel channel;
    private final UserServiceGrpc.UserServiceBlockingStub stub;

    public UserNames(@Value("${foodsave.grpc.client.user:localhost:9082}") String target) {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = UserServiceGrpc.newBlockingStub(channel);
    }

    /** По id (keycloak или внутреннему). Кого не нашли — нет в ответе. */
    public Map<UUID, Person> of(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        try {
            var resp = stub.withDeadlineAfter(3, TimeUnit.SECONDS).getUsersByIds(
                    GetUsersByIdsRequest.newBuilder()
                            .addAllUserIds(ids.stream().map(UUID::toString).toList()).build());
            Map<UUID, Person> out = new HashMap<>();
            for (UserResponse u : resp.getUsersList()) {
                Person p = new Person(shortName(u.getFirstName(), u.getLastName()),
                        u.getAvatarUrl().isBlank() ? null : u.getAvatarUrl());
                out.put(UUID.fromString(u.getId()), p);
                if (!u.getKeycloakId().isBlank()) out.put(UUID.fromString(u.getKeycloakId()), p);
            }
            return out;
        } catch (Exception e) {
            log.warn("user names unavailable: {}", e.getMessage());
            return Map.of();
        }
    }

    /** «Бехруз Т.» — в общем рейтинге фамилию целиком не показываем. */
    static String shortName(String first, String last) {
        String f = first == null ? "" : first.trim();
        String l = last == null ? "" : last.trim();
        if (f.isEmpty() && l.isEmpty()) return null;
        // Заглушка, которую ставит регистрация без имени, — это не имя человека.
        if (f.equalsIgnoreCase("FoodSave") && (l.isEmpty() || l.equalsIgnoreCase("User"))) return null;
        if (l.equals("-")) l = "";
        if (f.isEmpty()) return l;
        return l.isEmpty() ? f : f + " " + l.substring(0, 1).toUpperCase() + ".";
    }

    @PreDestroy
    void shutdown() {
        try { channel.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
