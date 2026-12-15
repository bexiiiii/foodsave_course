package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.sender.EmailSender;
import kz.foodsave.notificationservice.sender.TelegramSender;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DailyReportDeliveryTest {

    private static final String HTML = "<b>FOODSAVE · отчёт за 28 октября</b>\nЗаказы: 42";

    @Test void recipients_are_comma_lists() {
        assertEquals(List.of("-100123", "456"), DailyReportDelivery.split(" -100123, 456,,456 "));
        assertEquals(List.of("a@foodsave.kz", "b@foodsave.kz"), DailyReportDelivery.split("a@foodsave.kz;b@foodsave.kz"));
        assertTrue(DailyReportDelivery.split("").isEmpty());
        assertTrue(DailyReportDelivery.split(null).isEmpty());
    }

    @Test void one_failing_chat_does_not_stop_the_rest_or_email() {
        TelegramSender telegram = mock(TelegramSender.class);
        EmailSender email = mock(EmailSender.class);
        when(telegram.configured()).thenReturn(true);
        when(telegram.sendHtml("bad", HTML)).thenThrow(new RuntimeException("chat not found"));
        when(telegram.sendHtml("good", HTML)).thenReturn("1");

        var r = new DailyReportDelivery(telegram, email, "bad,good", "team@foodsave.kz")
                .deliver("2026-10-28", "FOODSAVE · отчёт за 28 октября", HTML, "text");

        assertEquals(1, r.telegramSent());
        assertEquals(1, r.telegramFailed());
        assertEquals(1, r.emailSent());
        verify(email).send("team@foodsave.kz", "FOODSAVE · отчёт за 28 октября",
                DailyReportDelivery.emailHtml(HTML));
    }

    @Test void unconfigured_channels_are_skipped() {
        TelegramSender telegram = mock(TelegramSender.class);
        EmailSender email = mock(EmailSender.class);
        when(telegram.configured()).thenReturn(false);

        var r = new DailyReportDelivery(telegram, email, "-100123", "")
                .deliver("2026-10-28", "s", HTML, "text");

        assertEquals(new DailyReportDelivery.Result(0, 0, 0, 0), r);
        verify(telegram, never()).sendHtml(anyString(), anyString());
        verify(email, never()).send(anyString(), anyString(), anyString());
    }

    @Test void email_keeps_line_breaks() {
        String body = DailyReportDelivery.emailHtml(HTML);
        assertTrue(body.contains("<b>FOODSAVE · отчёт за 28 октября</b><br>\nЗаказы: 42"), body);
        assertTrue(body.startsWith("<div"));
    }

    @Test void oversized_html_falls_back_to_escaped_plain_text() {
        String big = "x".repeat(5000);
        String out = DailyReportDelivery.telegramText(big, "a < b & c");
        assertEquals("a &lt; b &amp; c", out);
        assertEquals(HTML, DailyReportDelivery.telegramText(HTML, "ignored"));
    }
}
