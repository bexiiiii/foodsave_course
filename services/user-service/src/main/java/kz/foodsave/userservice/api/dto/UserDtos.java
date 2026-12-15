package kz.foodsave.userservice.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import kz.foodsave.userservice.domain.UserAccount;

import java.time.Instant;
import java.util.UUID;

public final class UserDtos {
    private UserDtos() {}

    public record UserResponse(
            UUID id,
            String foodsaveId,
            String phone,
            String email,
            String firstName,
            String lastName,
            String avatarUrl,
            String locale,
            boolean active,
            Instant createdAt,
            /** false — номер вписан самим покупателем без SMS-подтверждения. */
            boolean phoneVerified
    ) {
        public static UserResponse from(UserAccount u) {
            return new UserResponse(
                    u.getId(), u.getFoodsaveId(), u.getPhone(), u.getEmail(),
                    u.getFirstName(), u.getLastName(), u.getAvatarUrl(),
                    u.getLocale(), u.isActive(), u.getCreatedAt(), u.isPhoneVerified()
            );
        }
    }

    public record UpdateProfileRequest(
            @Size(max = 100) String firstName,
            @Size(max = 100) String lastName,
            @Email @Size(max = 255) String email,
            @Size(min = 2, max = 5) String locale,
            /** Номер для связи; пустая строка — убрать неподтверждённый номер. */
            @Size(max = 24) String phone
    ) {
        public UpdateProfileRequest(String firstName, String lastName, String email, String locale) {
            this(firstName, lastName, email, locale, null);
        }
    }

    public record FoodsaveIdResponse(String foodsaveId) {}
}
