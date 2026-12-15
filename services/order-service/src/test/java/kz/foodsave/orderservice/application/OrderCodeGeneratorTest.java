package kz.foodsave.orderservice.application;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OrderCodeGenerator — критичный компонент для безопасности.
 * Тесты покрывают: алфавит (без 0/O/1/I/L), детерминированный хэш, нормализацию,
 * статистическую уникальность за выборку.
 */
class OrderCodeGeneratorTest {

    private final OrderCodeGenerator gen = new OrderCodeGenerator("test-secret-12345", "");

    @Test
    void generate_alwaysProducesSixCharsFromSafeAlphabet() {
        for (int i = 0; i < 1_000; i++) {
            String code = gen.generate();
            assertThat(code).hasSize(6);
            assertThat(code).matches("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}");
            // Запрещённые символы (визуально похожие)
            assertThat(code).doesNotContain("0").doesNotContain("O");
            assertThat(code).doesNotContain("1").doesNotContain("I").doesNotContain("L");
        }
    }

    @Test
    void generate_hasHighCollisionResistance() {
        // 10_000 кодов, ожидаемая коллизия по pigeonhole для 6-знач. кода из 30 символов
        // (30^6 ≈ 729M) — ничтожна. На практике 0 коллизий.
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) codes.add(gen.generate());
        assertThat(codes).hasSizeGreaterThan(9_995); // допускаем редкую коллизию
    }

    @Test
    void hash_isDeterministic() {
        UUID partnerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        String h1 = gen.hash(partnerId, "ABC234");
        String h2 = gen.hash(partnerId, "ABC234");
        assertThat(h1).isEqualTo(h2);
        assertThat(h1).hasSize(64); // SHA-256 hex
    }

    @Test
    void hash_differsForDifferentPartnerId() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        String h1 = gen.hash(p1, "ABC234");
        String h2 = gen.hash(p2, "ABC234");
        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    void hash_differsForDifferentCodes() {
        UUID partnerId = UUID.randomUUID();
        assertThat(gen.hash(partnerId, "ABC234")).isNotEqualTo(gen.hash(partnerId, "ABC235"));
    }

    @Test
    void hash_secretAffectsDigest() {
        OrderCodeGenerator g1 = new OrderCodeGenerator("secret-A", "");
        OrderCodeGenerator g2 = new OrderCodeGenerator("secret-B", "");
        UUID partnerId = UUID.randomUUID();
        assertThat(g1.hash(partnerId, "ABC234")).isNotEqualTo(g2.hash(partnerId, "ABC234"));
    }

    @Test
    void normalize_trimAndUppercase() {
        assertThat(gen.normalize("  abc234  ")).isEqualTo("ABC234");
        assertThat(gen.normalize("AbC234")).isEqualTo("ABC234");
    }

    @Test
    void normalize_handlesNull() {
        assertThat(gen.normalize(null)).isNull();
    }

}
