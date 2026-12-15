package kz.foodsave.authservice.application;

import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StaffRolesTest {

    @Test
    void managerGetsBothStaffRoles() {
        assertThat(KeycloakTokenService.staffRolesFor("PARTNER_MANAGER"))
                .containsExactly("PARTNER_MANAGER", "PARTNER_STAFF");
        assertThat(KeycloakTokenService.staffRolesFor("manager"))
                .containsExactly("PARTNER_MANAGER", "PARTNER_STAFF");
    }

    @Test
    void staffGetsOnlyStaffRole() {
        assertThat(KeycloakTokenService.staffRolesFor("PARTNER_STAFF")).containsExactly("PARTNER_STAFF");
        assertThat(KeycloakTokenService.staffRolesFor("STAFF")).containsExactly("PARTNER_STAFF");
    }

    @Test
    void ownerAndUnknownRolesAreRefused() {
        // Через приглашение нельзя выдать права владельца или админа.
        for (String role : List.of("PARTNER", "PARTNER_OWNER", "ADMIN", "")) {
            assertThatThrownBy(() -> KeycloakTokenService.staffRolesFor(role))
                    .isInstanceOf(FoodSaveException.class);
        }
    }

    @Test
    void revokableRolesNeverIncludeOwnerOrCustomer() {
        assertThat(KeycloakTokenService.STAFF_ROLES)
                .containsExactlyInAnyOrder("PARTNER_MANAGER", "PARTNER_STAFF")
                .doesNotContain("PARTNER", "PARTNER_OWNER", "CUSTOMER", "ADMIN", "SUPER_ADMIN");
    }
}
