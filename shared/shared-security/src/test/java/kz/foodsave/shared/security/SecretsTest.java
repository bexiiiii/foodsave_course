package kz.foodsave.shared.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretsTest {

    private static final String REAL = "a3f9c1e07b5d4f2a9e8c6b4d2f0a1c3e";

    @Test
    void prodRefusesSourceCodeDefaults() {
        for (String placeholder : new String[]{"CHANGE-ME-PRODUCTION", "dev-pickup-secret-change-in-prod", "dev-secret-change-me", "", "short"}) {
            assertThatThrownBy(() -> Secrets.require(placeholder, "X_SECRET", "prod"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("X_SECRET");
        }
    }

    @Test
    void prodAcceptsRealSecret() {
        assertThat(Secrets.require(REAL, "X_SECRET", "prod")).isEqualTo(REAL);
        assertThat(Secrets.require(REAL, "X_SECRET", "docker, prod")).isEqualTo(REAL);
    }

    @Test
    void devKeepsDefaultsForLocalRuns() {
        assertThat(Secrets.require("dev-secret-change-me", "X_SECRET", "")).isEqualTo("dev-secret-change-me");
        assertThat(Secrets.require("CHANGE-ME-PRODUCTION", "X_SECRET", "dev")).isEqualTo("CHANGE-ME-PRODUCTION");
    }
}
