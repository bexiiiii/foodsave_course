package kz.foodsave.shared.security.web;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.DateTimeException;
import java.time.temporal.TemporalAccessor;

/**
 * {@link Instant} в HTTP-JSON — местным временем Астаны без зоны
 * ({@code 2026-10-22T07:30:00}), а не UTC ({@code …T02:30:00Z}).
 *
 * <p>Вышедшее клиентское приложение выводит {@code dt.hour} без {@code toLocal()},
 * и окно выдачи 07:30–23:00 читалось как 02:30–18:00. Dart разбирает строку без
 * зоны как местное время, поэтому так все Flutter-клиенты показывают и сравнивают
 * время верно. Только HTTP: события RabbitMQ и gRPC идут своими маппингами.</p>
 *
 * <p>На входе принимается и UTC/смещение, и время без зоны (считается Астаной) —
 * клиент может вернуть полученное значение как есть.</p>
 */
public final class AlmatyInstantJson {

    public static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final DateTimeFormatter OUT = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private AlmatyInstantJson() {}

    public static SimpleModule module() {
        SimpleModule m = new SimpleModule("almaty-instant");
        m.addSerializer(Instant.class, new Ser());
        m.addDeserializer(Instant.class, new Deser());
        return m;
    }

    static Instant parse(String s) {
        TemporalAccessor t = DateTimeFormatter.ISO_DATE_TIME.parseBest(s.trim(), ZonedDateTime::from, LocalDateTime::from);
        return t instanceof ZonedDateTime z ? z.toInstant() : ((LocalDateTime) t).atZone(ALMATY).toInstant();
    }

    static final class Ser extends StdSerializer<Instant> {
        Ser() { super(Instant.class); }

        @Override
        public void serialize(Instant value, JsonGenerator gen, SerializationContext ctx) {
            gen.writeString(OUT.format(LocalDateTime.ofInstant(value, ALMATY)));
        }
    }

    static final class Deser extends StdDeserializer<Instant> {
        Deser() { super(Instant.class); }

        @Override
        public Instant deserialize(JsonParser p, DeserializationContext ctx) {
            // Только ISO-строки: числовые метки клиентам не нужны, а большой BigDecimal — повод для DoS.
            if (p.currentToken() != JsonToken.VALUE_STRING) {
                return (Instant) ctx.handleUnexpectedToken(Instant.class, p);
            }
            String s = p.getValueAsString();
            if (s == null || s.isBlank()) return null;
            try {
                return parse(s);
            } catch (DateTimeException e) {
                return (Instant) ctx.handleWeirdStringValue(Instant.class, s, "not an ISO date-time");
            }
        }
    }
}
