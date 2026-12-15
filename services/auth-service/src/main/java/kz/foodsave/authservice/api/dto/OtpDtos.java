package kz.foodsave.authservice.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class OtpDtos {
    private OtpDtos() {}

    /**
     * Телефон сохраняется в аккаунте (идентификатор), но верификация —
     * по email через Resend. SMS OTP временно отключён.
     */
    public record SendOtpRequest(
            @NotBlank @Pattern(regexp = "^\\+7\\d{10}$", message = "Phone must be Kazakh format +7XXXXXXXXXX")
            String phone,
            @NotBlank @Email String email,
            String locale
    ) {}

    public record SendOtpResponse(String message, int retryAfterSeconds) {}

    public record VerifyOtpRequest(
            @NotBlank @Pattern(regexp = "^\\+7\\d{10}$") String phone,
            @NotBlank @Email String email,
            @NotBlank @Size(min = 6, max = 6) String code
    ) {}

    public record TokenResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresIn
    ) {}

    public record RefreshTokenRequest(@NotBlank String refreshToken) {}

    public record LogoutRequest(@NotBlank String refreshToken) {}
}
