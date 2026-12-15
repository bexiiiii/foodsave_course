package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.notificationservice.sender.TelegramSender;
import kz.foodsave.proto.user.UserResponse;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SupportTelegramAlertTest {

    private static final UUID USER = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static NeighbourClients neighboursWith(UserResponse user) {
        NeighbourClients n = mock(NeighbourClients.class);
        when(n.contacts(any())).thenReturn(user == null ? Map.of() : Map.of(USER.toString(), user));
        return n;
    }

    private static TelegramSender telegram(boolean configured) {
        TelegramSender t = mock(TelegramSender.class);
        when(t.configured()).thenReturn(configured);
        return t;
    }

    @Test void every_chat_gets_the_name_and_the_text() {
        TelegramSender tg = telegram(true);
        var user = UserResponse.newBuilder().setFirstName("Айгерим").setLastName("Сапарова").build();

        int sent = new SupportTelegramAlert(tg, neighboursWith(user), "111, 222")
                .customerWrote(USER.toString(), "Не могу оплатить заказ", "Оплата");

        String expected = "💬 Пишет в поддержку <b>Айгерим Сапарова</b> с таким текстом:\nНе могу оплатить заказ";
        assertEquals(2, sent);
        verify(tg).sendHtml("111", expected);
        verify(tg).sendHtml("222", expected);
    }

    @Test void one_failing_chat_does_not_stop_the_rest() {
        TelegramSender tg = telegram(true);
        when(tg.sendHtml(anyString(), anyString())).thenReturn("1");
        when(tg.sendHtml(org.mockito.ArgumentMatchers.eq("bad"), anyString()))
                .thenThrow(new RuntimeException("chat not found"));

        assertEquals(1, new SupportTelegramAlert(tg, neighboursWith(null), "bad,good")
                .customerWrote(USER.toString(), "текст", null));
    }

    @Test void customer_text_cannot_break_telegram_markup() {
        assertEquals("💬 Пишет в поддержку <b>A &amp; B</b> с таким текстом:\n&lt;b&gt;1 &lt; 2&lt;/b&gt;",
                SupportTelegramAlert.render("A & B", "<b>1 < 2</b>"));
    }

    @Test void long_text_is_cut_to_fit_one_message() {
        String message = SupportTelegramAlert.render("Имя", "я".repeat(6000));
        assertTrue(message.length() < 4096);
        assertTrue(message.endsWith("…"));
    }

    @Test void name_falls_back_to_phone_then_to_a_generic_word() {
        var phoneOnly = UserResponse.newBuilder().setPhone("+77010000000").build();
        assertEquals("+77010000000",
                new SupportTelegramAlert(telegram(true), neighboursWith(phoneOnly), "1").customerName(USER.toString()));
        assertEquals("покупатель",
                new SupportTelegramAlert(telegram(true), neighboursWith(null), "1").customerName(USER.toString()));
        assertEquals("покупатель",
                new SupportTelegramAlert(telegram(true), neighboursWith(null), "1").customerName("not-a-uuid"));
    }

    @Test void empty_ticket_text_falls_back_to_subject_and_blank_is_not_sent() {
        TelegramSender tg = telegram(true);
        var alert = new SupportTelegramAlert(tg, neighboursWith(null), "1");

        assertEquals(1, alert.customerWrote(USER.toString(), " ", "Вопрос по заказу"));
        verify(tg).sendHtml("1", "💬 Пишет в поддержку <b>покупатель</b> с таким текстом:\nВопрос по заказу");
        assertEquals(0, alert.customerWrote(USER.toString(), "", " "));
    }

    @Test void nothing_is_sent_without_token_or_chats() {
        TelegramSender off = telegram(false);
        assertEquals(0, new SupportTelegramAlert(off, neighboursWith(null), "1").customerWrote(USER.toString(), "x", null));
        verify(off, never()).sendHtml(anyString(), anyString());

        TelegramSender on = telegram(true);
        assertEquals(0, new SupportTelegramAlert(on, neighboursWith(null), "").customerWrote(USER.toString(), "x", null));
        verify(on, never()).sendHtml(anyString(), anyString());
    }
}
