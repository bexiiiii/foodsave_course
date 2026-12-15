package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.customer.CustomerRegisteredEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.userservice.domain.UserAccount;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Сообщает команде о новом покупателе. Отправка — после коммита: если
 * транзакция откатится, пуша о несуществующем профиле не будет. Сбой брокера
 * регистрацию не ломает.
 */
@Component
public class CustomerRegisteredPublisher {

    private static final Logger log = LoggerFactory.getLogger(CustomerRegisteredPublisher.class);

    private final RabbitTemplate rabbit;

    public CustomerRegisteredPublisher(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    public void publish(UserAccount u) {
        // Событие собираем при отправке: имя и телефон дозаполняются в той же транзакции.
        Runnable send = () -> {
            try {
                var event = new CustomerRegisteredEvent(u.getId().toString(), u.getFoodsaveId(),
                        u.getFirstName(), mask(u.getPhone()));
                rabbit.convertAndSend(RabbitExchanges.NOTIFICATION_EVENTS,
                        RabbitExchanges.Routing.CUSTOMER_REGISTERED,
                        FoodSaveEvent.of("CUSTOMER_REGISTERED", event));
            } catch (Exception e) {
                log.warn("customer.registered for {} not sent: {}", u.getId(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { send.run(); }
            });
        } else {
            send.run();
        }
    }

    /** +7 701 *** ** 67 — достаточно, чтобы узнать человека, не раскрывая номер. */
    static String mask(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("\\D", "");
        if (d.length() < 11) return null;
        return "+" + d.charAt(0) + " " + d.substring(1, 4) + " *** ** " + d.substring(d.length() - 2);
    }
}
