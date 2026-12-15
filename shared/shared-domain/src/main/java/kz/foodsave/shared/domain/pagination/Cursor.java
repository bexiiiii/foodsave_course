package kz.foodsave.shared.domain.pagination;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Курсорная пагинация (keyset). НЕ offset — стабильна при вставках,
 * O(log n) даже на 10M+ строк, не «дублирует» элементы при concurrent inserts.
 *
 * Формат токена — base64-url(sortValue + "|" + lastId), где
 *   sortValue = String|Long|Instant (epoch sec)|BigDecimal (toPlainString)
 *   lastId    = UUID
 *
 * Пример: cursor=eyJjcmVhdGVkX2F0fGlkIn0 → next page starts AFTER tuple (sortValue, id).
 */
public final class Cursor {

    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();

    private Cursor() {}

    /** Закодировать курсор: sortValue (toString) + "|" + lastId. */
    public static String encode(String sortValue, UUID lastId) {
        if (sortValue == null || lastId == null) return null;
        String raw = sortValue + "|" + lastId;
        return ENC.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Декодировать. Возвращает null если cursor пуст/невалиден (фронт начинает с начала). */
    public static Decoded decode(String token) {
        if (token == null || token.isBlank()) return null;
        try {
            String raw = new String(DEC.decode(token), StandardCharsets.UTF_8);
            int sep = raw.lastIndexOf('|');
            if (sep <= 0) return null;
            String sortValue = raw.substring(0, sep);
            UUID lastId = UUID.fromString(raw.substring(sep + 1));
            return new Decoded(sortValue, lastId);
        } catch (Exception e) {
            return null;
        }
    }

    /** Page-результат. nextCursor == null → конец списка. */
    public record Page<T>(List<T> items, String nextCursor, boolean hasMore) {}

    public record Decoded(String sortValue, UUID lastId) {}
}
