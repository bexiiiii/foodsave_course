package kz.foodsave.boxservice.config;

import kz.foodsave.shared.messaging.DlqTopology;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BoxRabbitTopology {

    public static final String Q_PARTNER_AVAILABILITY = "box.partner.availability";
    public static final String Q_PARTNER_EXPOSURE = "box.partner.exposure";

    @Bean
    public TopicExchange partnerEventsExchange() {
        return new TopicExchange(RabbitExchanges.PARTNER_EVENTS, true, false);
    }

    @Bean
    public TopicExchange adminEventsExchange() {
        return new TopicExchange(RabbitExchanges.ADMIN_EVENTS, true, false);
    }

    @Bean
    public Queue boxPartnerAvailabilityQueue() {
        return DlqTopology.criticalQueue(Q_PARTNER_AVAILABILITY);
    }

    @Bean public Queue boxPartnerExposureQueue() { return DlqTopology.criticalQueue(Q_PARTNER_EXPOSURE); }
    @Bean public Queue boxPartnerExposureDlq() { return DlqTopology.dlqFor(Q_PARTNER_EXPOSURE); }

    @Bean
    public Queue boxPartnerAvailabilityDlq() {
        return DlqTopology.dlqFor(Q_PARTNER_AVAILABILITY);
    }

    @Bean
    public Binding bBoxPartnerAvailability(Queue boxPartnerAvailabilityQueue, TopicExchange partnerEventsExchange) {
        return BindingBuilder.bind(boxPartnerAvailabilityQueue)
                .to(partnerEventsExchange).with("partner.availability.changed");
    }

    @Bean public Binding bBoxPartnerExposure(Queue boxPartnerExposureQueue, TopicExchange adminEventsExchange) {
        return BindingBuilder.bind(boxPartnerExposureQueue).to(adminEventsExchange)
                .with(RabbitExchanges.Routing.PARTNER_EXPOSURE_CHANGED);
    }

    @Bean
    public Binding bDlqBoxPartnerAvailability(Queue boxPartnerAvailabilityDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(boxPartnerAvailabilityDlq, dlxExchange, Q_PARTNER_AVAILABILITY);
    }

    @Bean public Binding bDlqBoxPartnerExposure(Queue boxPartnerExposureDlq, TopicExchange dlxExchange) {
        return DlqTopology.dlqBinding(boxPartnerExposureDlq, dlxExchange, Q_PARTNER_EXPOSURE);
    }
}
