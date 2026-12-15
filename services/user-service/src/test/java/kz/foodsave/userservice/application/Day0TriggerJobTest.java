package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.customer.CustomerReactivationTriggerEvent;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Day0TriggerJobTest {

    private static final UUID KEYCLOAK = UUID.fromString("22222222-0000-0000-0000-000000000002");

    @Test
    void eventIsAddressedToTheKeycloakIdNotTheInternalId() {
        UserAccount u = new UserAccount(KEYCLOAK, "FS-1", "+77000000000", null, "ru");
        assertNotEquals(KEYCLOAK, u.getId());

        CustomerReactivationTriggerEvent ev = Day0TriggerJob.event(u);

        assertEquals(KEYCLOAK.toString(), ev.customerId());
        assertEquals("DAY0_NO_PURCHASE", ev.trigger());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dailyJobLooksTwoDaysBackSoASuppressedPushGetsASecondChance() {
        UserAccountRepository users = mock(UserAccountRepository.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        UserAccount u = new UserAccount(KEYCLOAK, "FS-1", "+77000000000", null, "ru");
        when(users.findByHasOrderedFalseAndCreatedAtBetween(any(), any())).thenReturn(List.of(u));

        new Day0TriggerJob(users, rabbit).run();

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(users).findByHasOrderedFalseAndCreatedAtBetween(from.capture(), to.capture());
        assertEquals(Duration.ofHours(48), Duration.between(from.getValue(), to.getValue()));

        ArgumentCaptor<Object> message = ArgumentCaptor.forClass(Object.class);
        verify(rabbit).convertAndSend(anyString(), anyString(), message.capture());
        Object payload = ((FoodSaveEvent<Object>) message.getValue()).payload();
        assertEquals(KEYCLOAK.toString(), ((CustomerReactivationTriggerEvent) payload).customerId());
    }
}
