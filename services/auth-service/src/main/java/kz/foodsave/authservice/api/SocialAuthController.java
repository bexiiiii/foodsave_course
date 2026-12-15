package kz.foodsave.authservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.api.dto.SocialAuthDtos;
import kz.foodsave.authservice.application.SocialAuthService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/social")
@Tag(name = "Social Auth", description = "Sign-in with Google / Apple")
public class SocialAuthController {

    private final SocialAuthService social;

    public SocialAuthController(SocialAuthService social) {
        this.social = social;
    }

    @Operation(summary = "Sign-in with Google — verify id_token, issue Keycloak tokens")
    @PostMapping("/google")
    public ResponseEntity<OtpDtos.TokenResponse> google(
            @Valid @RequestBody SocialAuthDtos.SocialLoginRequest req) {
        return ResponseEntity.ok(social.loginWithGoogle(req.idToken()));
    }

    @Operation(summary = "Sign-in with Apple — verify id_token, issue Keycloak tokens")
    @PostMapping("/apple")
    public ResponseEntity<OtpDtos.TokenResponse> apple(
            @Valid @RequestBody SocialAuthDtos.SocialLoginRequest req) {
        return ResponseEntity.ok(social.loginWithApple(req.idToken(), req.firstName(), req.lastName(), req.authorizationCode()));
    }
}
