package kz.foodsave.cartservice.api.dto;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ser.std.StdSerializer;

import java.time.Instant;

/**
 * Время корзины в HTTP-ответе — UTC ({@code 2026-11-02T17:50:12.407363716Z}), как отдавал
 * отдельный cart-service. В order-service на все Instant стоит время Астаны
 * ({@code AlmatyInstantJson}); выпущенные приложения ждут от корзины прежний формат.
 */
public final class UtcInstantJson extends StdSerializer<Instant> {

    public UtcInstantJson() { super(Instant.class); }

    @Override
    public void serialize(Instant value, JsonGenerator gen, SerializationContext ctx) {
        gen.writeString(value.toString());
    }
}
