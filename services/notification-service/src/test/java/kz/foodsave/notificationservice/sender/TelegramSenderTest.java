package kz.foodsave.notificationservice.sender;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelegramSenderTest {

    @Test void token_never_leaks_into_errors() {
        var sender = new TelegramSender("123:SECRET", new ObjectMapper());
        assertTrue(sender.configured());
        assertEquals("I/O error on POST request for \"https://api.telegram.org/bot***/sendMessage\"",
                sender.redact("I/O error on POST request for \"https://api.telegram.org/bot123:SECRET/sendMessage\""));
    }

    @Test void blank_token_means_not_configured() {
        var sender = new TelegramSender("  ", new ObjectMapper());
        assertFalse(sender.configured());
        assertThrows(IllegalStateException.class, () -> sender.sendHtml("-100123", "<b>x</b>"));
    }
}
