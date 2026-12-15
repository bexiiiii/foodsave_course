package kz.foodsave.supportservice.application;

import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.supportservice.domain.MessageAuthorType;
import kz.foodsave.supportservice.domain.SupportAuditRepository;
import kz.foodsave.supportservice.domain.Ticket;
import kz.foodsave.supportservice.domain.TicketMessage;
import kz.foodsave.supportservice.domain.TicketMessageRepository;
import kz.foodsave.supportservice.domain.TicketRepository;
import kz.foodsave.supportservice.domain.TicketStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TicketAutoReplyTest {

    private final TicketRepository tickets = mock(TicketRepository.class);
    private final TicketMessageRepository messages = mock(TicketMessageRepository.class);
    private final SupportAuditRepository audit = mock(SupportAuditRepository.class);
    private final EventPublisher events = mock(EventPublisher.class);

    private TicketService service(boolean enabled) {
        when(messages.save(any(TicketMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        return new TicketService(tickets, messages, audit, new SlaPolicy(24), events, enabled, "");
    }

    private Ticket ticket(String reason) {
        Ticket t = new Ticket(UUID.randomUUID(), null, UUID.randomUUID(), "GENERAL", reason, "Тема", null);
        when(tickets.findById(t.getId())).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void firstAssignSendsAutoReplyOnce() {
        TicketService svc = service(true);
        Ticket t = ticket("NOT_GIVEN");

        svc.assign(t.getId(), UUID.randomUUID(), UUID.randomUUID(), "ADMIN");
        svc.changeStatus(t.getId(), TicketStatus.IN_PROGRESS, UUID.randomUUID(), "ADMIN");
        svc.assign(t.getId(), UUID.randomUUID(), UUID.randomUUID(), "ADMIN");

        ArgumentCaptor<TicketMessage> captor = ArgumentCaptor.forClass(TicketMessage.class);
        verify(messages, times(1)).save(captor.capture());
        TicketMessage m = captor.getValue();
        assertEquals(MessageAuthorType.SYSTEM, m.getAuthorType());
        assertFalse(m.isInternal());
        assertEquals(TicketService.DEFAULT_AUTO_REPLY, m.getBody());
        assertNotNull(t.getAutoReplySentAt());
        assertEquals(m.getId(), t.getLastSupportMessageId());
        // Без активной транзакции уведомление уходит сразу
        verify(events, times(1)).publish(anyString(), anyString(), any(), eq("TICKET_SUPPORT_MESSAGE"));
    }

    @Test
    void inProgressTriggersAutoReply() {
        TicketService svc = service(true);
        Ticket t = ticket("STALE");

        svc.changeStatus(t.getId(), TicketStatus.IN_PROGRESS, UUID.randomUUID(), "ADMIN");

        verify(messages, times(1)).save(any(TicketMessage.class));
        assertNotNull(t.getAutoReplySentAt());
    }

    @Test
    void disabledOrSupportInitiatedDoesNotReply() {
        TicketService off = service(false);
        Ticket t1 = ticket("STALE");
        off.assign(t1.getId(), UUID.randomUUID(), UUID.randomUUID(), "ADMIN");
        assertNull(t1.getAutoReplySentAt());

        TicketService on = service(true);
        Ticket t2 = ticket("SUPPORT_INITIATED");
        on.changeStatus(t2.getId(), TicketStatus.IN_PROGRESS, UUID.randomUUID(), "ADMIN");
        assertNull(t2.getAutoReplySentAt());

        verify(messages, never()).save(any(TicketMessage.class));
    }
}
