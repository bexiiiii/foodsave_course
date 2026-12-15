package kz.foodsave.analyticsservice.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

/**
 * Отчёт по пушам покупателям за период: отправлено → открыто → заказ за 24 часа →
 * отписки, по каждому шаблону и по каждой рассылке, с контрольной группой.
 *
 * <p>Основная группа — кому пуш отправлен. Контрольная — постоянные ~10% покупателей,
 * которым автоматические маркетинговые пуши намеренно не отправляются: по ним видно,
 * сколько заказов было бы и без пуша. Разница orderRate − controlOrderRate — прирост
 * от пуша. При десятках получателей эти проценты шумные — смотрите на абсолютные числа.</p>
 *
 * @param sent             дошло до FCM (сообщений; человек с двумя телефонами — одно)
 * @param opened           из них открыто нажатием на пуш
 * @param orders24h        заказы получивших за 24 часа после пуша (последний пуш перед заказом)
 * @param unsubscribed24h  отписки за 24 часа после пуша
 * @param held             контрольная группа: «мог бы получить», но не отправлено
 * @param controlOrders24h заказы контрольной группы за те же 24 часа
 */
public record PushCampaignReport(Instant from, Instant to, long sent, long opened, long orders24h,
                                 long unsubscribed24h, long held, long controlOrders24h,
                                 double openRate, double orderRate, double unsubscribeRate,
                                 double controlOrderRate, double orderLift, List<Line> rows) {

    /**
     * @param kind             TEMPLATE — автоматический пуш по шаблону, BROADCAST — рассылка из админки
     * @param openRate         opened / sent, %
     * @param orderRate        orders24h / sent, %
     * @param unsubscribeRate  unsubscribed24h / sent, %
     * @param controlOrderRate controlOrders24h / held, %
     * @param orderLift        orderRate − controlOrderRate, процентных пунктов (0, если контрольной группы нет)
     */
    public record Line(String kind, String templateId, String broadcastId, String campaignId, String title,
                       long sent, long recipients, long opened, long orders24h, long unsubscribed24h,
                       long held, long controlOrders24h,
                       double openRate, double orderRate, double unsubscribeRate,
                       double controlOrderRate, double orderLift,
                       Instant firstSentAt, Instant lastSentAt) {}

    public static PushCampaignReport of(Instant from, Instant to, List<PushCampaignRepository.Row> rows) {
        long sent = 0, opened = 0, orders = 0, unsub = 0, held = 0, controlOrders = 0;
        List<Line> lines = new java.util.ArrayList<>(rows.size());
        for (PushCampaignRepository.Row r : rows) {
            sent += r.sent();
            opened += r.opened();
            orders += r.orders24h();
            unsub += r.unsubscribed24h();
            held += r.held();
            controlOrders += r.controlOrders24h();
            lines.add(new Line(r.kind(), r.templateId(), r.broadcastId(), r.campaignId(), r.title(),
                    r.sent(), r.recipients(), r.opened(), r.orders24h(), r.unsubscribed24h(),
                    r.held(), r.controlOrders24h(),
                    percent(r.opened(), r.sent()), percent(r.orders24h(), r.sent()),
                    percent(r.unsubscribed24h(), r.sent()), percent(r.controlOrders24h(), r.held()),
                    lift(r.orders24h(), r.sent(), r.controlOrders24h(), r.held()),
                    r.firstSentAt(), r.lastSentAt()));
        }
        return new PushCampaignReport(from, to, sent, opened, orders, unsub, held, controlOrders,
                percent(opened, sent), percent(orders, sent), percent(unsub, sent),
                percent(controlOrders, held), lift(orders, sent, controlOrders, held), lines);
    }

    /** Доля в процентах с одним знаком; 0, если делить не на что. */
    static double percent(long part, long whole) {
        if (whole <= 0) return 0;
        return BigDecimal.valueOf(part * 100.0 / whole).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    /** Прирост конверсии в заказ от пуша, п.п.; без контрольной группы или отправок сравнивать не с чем. */
    static double lift(long orders, long sent, long controlOrders, long held) {
        if (sent <= 0 || held <= 0) return 0;
        return BigDecimal.valueOf(orders * 100.0 / sent - controlOrders * 100.0 / held)
                .setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}
