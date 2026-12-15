package kz.foodsave.shared.security.web;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AlmatyInstantJsonTest {

    record Box(Instant pickupWindowStart) {}

    private final JsonMapper mapper = JsonMapper.builder().addModule(AlmatyInstantJson.module()).build();

    @Test
    void writesAlmatyLocalTime() {
        String json = mapper.writeValueAsString(new Box(Instant.parse("2026-10-22T02:30:00Z")));
        assertEquals("{\"pickupWindowStart\":\"2026-10-22T07:30:00\"}", json);
    }

    @Test
    void readsUtcOffsetAndLocal() {
        Instant expected = Instant.parse("2026-10-22T02:30:00Z");
        assertEquals(expected, mapper.readValue("{\"pickupWindowStart\":\"2026-10-22T02:30:00Z\"}", Box.class).pickupWindowStart());
        assertEquals(expected, mapper.readValue("{\"pickupWindowStart\":\"2026-10-22T07:30:00+05:00\"}", Box.class).pickupWindowStart());
        assertEquals(expected, mapper.readValue("{\"pickupWindowStart\":\"2026-10-22T07:30:00.000\"}", Box.class).pickupWindowStart());
    }
}
