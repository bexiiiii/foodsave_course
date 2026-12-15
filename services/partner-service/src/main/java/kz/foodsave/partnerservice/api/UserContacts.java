package kz.foodsave.partnerservice.api;

import kz.foodsave.partnerservice.grpc.DashboardGrpcClients;
import kz.foodsave.proto.user.GetUsersByIdsRequest;
import kz.foodsave.proto.user.UserResponse;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Контакты людей по keycloak-id из user-service одним батчем.
 * user-service недоступен — пустая карта: список всё равно показываем.
 */
@Component
class UserContacts {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(UserContacts.class);

    private final DashboardGrpcClients grpc;

    UserContacts(DashboardGrpcClients grpc) {
        this.grpc = grpc;
    }

    Map<String, UserResponse> byKeycloakIds(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        try {
            GetUsersByIdsRequest.Builder req = GetUsersByIdsRequest.newBuilder();
            ids.forEach(id -> req.addUserIds(String.valueOf(id)));
            Map<String, UserResponse> result = new HashMap<>();
            grpc.user().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUsersByIds(req.build())
                    .getUsersList()
                    .forEach(user -> result.put(user.getKeycloakId(), user));
            return result;
        } catch (Exception e) {
            log.warn("user contacts lookup failed: {}", e.getMessage());
            return Map.of();
        }
    }
}
