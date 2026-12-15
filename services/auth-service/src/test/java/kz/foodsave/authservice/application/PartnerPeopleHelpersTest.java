package kz.foodsave.authservice.application;

import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.UserRepresentation;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Помощники админского управления людьми заведения. */
class PartnerPeopleHelpersTest {

    @Test
    void ownerGetsPartnerAndOwnerRoles() {
        assertThat(KeycloakTokenService.venueRolesFor("OWNER")).containsExactly("PARTNER", "PARTNER_OWNER");
        assertThat(KeycloakTokenService.venueRolesFor("partner_owner")).containsExactly("PARTNER", "PARTNER_OWNER");
    }

    @Test
    void managerAndStaffRolesMatchInvitations() {
        assertThat(KeycloakTokenService.venueRolesFor("MANAGER")).containsExactly("PARTNER_MANAGER", "PARTNER_STAFF");
        assertThat(KeycloakTokenService.venueRolesFor("PARTNER_STAFF")).containsExactly("PARTNER_STAFF");
    }

    @Test
    void adminRolesCannotBeGivenThroughVenue() {
        for (String role : List.of("ADMIN", "SUPER_ADMIN", "CUSTOMER", "")) {
            assertThatThrownBy(() -> KeycloakTokenService.venueRolesFor(role))
                    .isInstanceOf(FoodSaveException.class)
                    .extracting(e -> ((FoodSaveException) e).getCode())
                    .isEqualTo("BAD_ROLE");
        }
    }

    @Test
    void removalTouchesOnlyVenueRoles() {
        assertThat(KeycloakTokenService.VENUE_ROLES)
                .containsExactlyInAnyOrder("PARTNER", "PARTNER_OWNER", "PARTNER_MANAGER", "PARTNER_STAFF")
                .doesNotContain("CUSTOMER", "ADMIN", "SUPER_ADMIN");
    }

    @Test
    void phoneIsStoredInLoginForm() {
        assertThat(KeycloakTokenService.adminPhone("8 (700) 123-45-67")).isEqualTo("+77001234567");
        assertThat(KeycloakTokenService.adminPhone("+7 700 123 45 67")).isEqualTo("+77001234567");
        assertThat(KeycloakTokenService.adminPhone("7001234567")).isEqualTo("+77001234567");
        assertThat(KeycloakTokenService.adminPhone("+998 90 123 45 67")).isEqualTo("+998901234567");
        assertThat(KeycloakTokenService.adminPhone("  ")).isNull();
        assertThat(KeycloakTokenService.adminPhone(null)).isNull();
    }

    @Test
    void garbagePhoneIsRefused() {
        for (String raw : List.of("123", "абв", "12345678901234567")) {
            assertThatThrownBy(() -> KeycloakTokenService.adminPhone(raw))
                    .isInstanceOf(FoodSaveException.class)
                    .extracting(e -> ((FoodSaveException) e).getCode())
                    .isEqualTo("BAD_PHONE");
        }
    }

    @Test
    void emailIsLowercasedAndBlankMeansNone() {
        assertThat(KeycloakTokenService.adminEmail(" Boss@Example.KZ ")).isEqualTo("boss@example.kz");
        assertThat(KeycloakTokenService.adminEmail("")).isNull();
        assertThat(KeycloakTokenService.adminEmail(null)).isNull();
    }

    @Test
    void keycloakPasswordPolicyIsExplainedInRussian() {
        assertThat(KeycloakTokenService.passwordPolicyMessage(
                "{\"error\":\"invalidPasswordMinLengthMessage\",\"error_description\":\"Invalid password: minimum length 8.\"}"))
                .isEqualTo("Пароль слишком короткий");
        assertThat(KeycloakTokenService.passwordPolicyMessage("{\"error\":\"invalidPasswordNotUsernameMessage\"}"))
                .isEqualTo("Пароль не должен совпадать с логином");
        assertThat(KeycloakTokenService.passwordPolicyMessage("{\"error\":\"invalidPasswordHistoryMessage\"}"))
                .contains("уже использовался");
        assertThat(KeycloakTokenService.passwordPolicyMessage(null)).contains("не короче 8 символов");
    }

    @Test
    void supportAccountIsRecognisedByAttributeOrLogin() {
        UserRepresentation byAttr = new UserRepresentation();
        byAttr.setUsername("someone@example.kz");
        byAttr.setAttributes(Map.of("support_account", List.of("true")));
        UserRepresentation byLogin = new UserRepresentation();
        byLogin.setUsername(KeycloakTokenService.supportUsername("p-1"));
        UserRepresentation person = new UserRepresentation();
        person.setUsername("cook@example.kz");

        assertThat(KeycloakTokenService.isSupportAccount(byAttr)).isTrue();
        assertThat(KeycloakTokenService.isSupportAccount(byLogin)).isTrue();
        assertThat(KeycloakTokenService.isSupportAccount(person)).isFalse();
    }
}
