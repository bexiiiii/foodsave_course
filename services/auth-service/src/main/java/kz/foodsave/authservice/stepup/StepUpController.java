package kz.foodsave.authservice.stepup;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth/step-up")
@Tag(name = "Step-up Auth")
@PreAuthorize("isAuthenticated()")
public class StepUpController {

    private final StepUpService service;
    private final boolean exposeOtpInDev;

    public StepUpController(StepUpService service,
                            @Value("${foodsave.stepup.expose-otp-in-dev:false}") boolean exposeOtpInDev) {
        this.service = service;
        this.exposeOtpInDev = exposeOtpInDev;
    }

    public record ChallengeRequest(
            @NotBlank @Pattern(regexp = "[A-Z_]+") String purpose
    ) {}

    public record ChallengeResponse(String challengeId, String devOtp) {}

    public record VerifyRequest(
            @NotBlank String challengeId,
            @NotBlank @Pattern(regexp = "\\d{6}") String otp,
            @NotBlank @Pattern(regexp = "[A-Z_]+") String purpose
    ) {}

    public record VerifyResponse(String elevatedToken, long expiresInSeconds) {}

    @Operation(summary = "Create step-up challenge — sends OTP to user (SMS / TOTP / biometric)")
    @PostMapping("/challenge")
    public ResponseEntity<ChallengeResponse> challenge(@Valid @RequestBody ChallengeRequest req) {
        UUID userId = currentUserId();
        StepUpService.Challenge c = service.createChallenge(userId, req.purpose());
        // В production: вызываем notification-service.SendNotification (SMS).
        // В dev/staging — можно показать OTP в response (для тестирования).
        return ResponseEntity.ok(new ChallengeResponse(
                c.challengeId(),
                exposeOtpInDev ? c.otp() : null));
    }

    @Operation(summary = "Verify OTP and receive elevated token (TTL 5 min, single-purpose)")
    @PostMapping("/verify")
    public ResponseEntity<VerifyResponse> verify(@Valid @RequestBody VerifyRequest req) {
        UUID userId = currentUserId();
        return service.verifyAndIssue(userId, req.purpose(), req.challengeId(), req.otp())
                .map(token -> ResponseEntity.ok(new VerifyResponse(token, 300L)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN).build());
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
