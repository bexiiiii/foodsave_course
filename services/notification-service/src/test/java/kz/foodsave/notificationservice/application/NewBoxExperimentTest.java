package kz.foodsave.notificationservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NewBoxExperimentTest {
    @Test void assignment_is_stable_and_uses_lunch_slot() {
        UUID user = UUID.fromString("00000000-0000-0000-0000-000000000001");
        ZonedDateTime lunch = ZonedDateTime.of(2026, 10, 8, 12, 0, 0, 0, ZoneId.of("Asia/Almaty"));
        String first = NewBoxExperiment.campaignFor(user, lunch);
        assertEquals(first, NewBoxExperiment.campaignFor(user, lunch));
        assertTrue(first.matches("new_box_lunch_[abc]"));
    }
}
