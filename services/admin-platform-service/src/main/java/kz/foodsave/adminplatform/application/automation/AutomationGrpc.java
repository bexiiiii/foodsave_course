package kz.foodsave.adminplatform.application.automation;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.analytics.AnalyticsServiceGrpc;
import kz.foodsave.proto.analytics.PartnerActivityRequest;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.box.ListLiveOffersRequest;
import kz.foodsave.proto.box.LiveOffer;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.GetPartnersByCityRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import kz.foodsave.proto.partner.PartnerStatus;
import kz.foodsave.proto.partner.UpdateStatusRequest;
import kz.foodsave.proto.review.PartnerRatingRequest;
import kz.foodsave.proto.review.PartnerRatingResponse;
import kz.foodsave.proto.review.ReviewServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Данные соседних сервисов для движка автоматизаций: заведения, активность, боксы, рейтинг. */
@Component
public class AutomationGrpc {

    private static final int DEADLINE_S = 5;

    private final List<ManagedChannel> channels = new ArrayList<>();
    private final PartnerServiceGrpc.PartnerServiceBlockingStub partners;
    private final AnalyticsServiceGrpc.AnalyticsServiceBlockingStub analytics;
    private final BoxServiceGrpc.BoxServiceBlockingStub boxes;
    private final ReviewServiceGrpc.ReviewServiceBlockingStub reviews;

    public AutomationGrpc(@Value("${foodsave.grpc.client.partner:${PARTNER_GRPC:localhost:9083}}") String partner,
                          @Value("${foodsave.grpc.client.analytics:${ANALYTICS_GRPC:localhost:9093}}") String analytics,
                          @Value("${foodsave.grpc.client.box:${BOX_GRPC:localhost:9086}}") String box,
                          @Value("${foodsave.grpc.client.review:${REVIEW_GRPC:localhost:9083}}") String review) {
        this.partners = PartnerServiceGrpc.newBlockingStub(channel(partner));
        this.analytics = AnalyticsServiceGrpc.newBlockingStub(channel(analytics));
        this.boxes = BoxServiceGrpc.newBlockingStub(channel(box));
        this.reviews = ReviewServiceGrpc.newBlockingStub(channel(review));
    }

    private ManagedChannel channel(String target) {
        ManagedChannel c = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        channels.add(c);
        return c;
    }

    /** Все активные заведения платформы (пустой city_id). */
    public List<PartnerResponse> activePartners() {
        return partners.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS)
                .getPartnersByCity(GetPartnersByCityRequest.newBuilder().setCityId("")
                        .setStatusFilter(PartnerStatus.ACTIVE).build())
                .getPartnersList();
    }

    public PartnerResponse partner(UUID id) {
        return partners.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS)
                .getPartner(GetPartnerRequest.newBuilder().setId(id.toString()).build());
    }

    public void suspend(UUID partnerId, String reason, UUID actor) {
        partners.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS).updatePartnerStatus(UpdateStatusRequest.newBuilder()
                .setId(partnerId.toString()).setNewStatus(PartnerStatus.SUSPENDED)
                .setReason(reason == null ? "" : reason)
                .setActorUserId(actor == null ? "" : actor.toString()).build());
    }

    /** Заказов заведения за последние days дней. */
    public long partnerOrders(UUID partnerId, int days) {
        return analytics.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS)
                .getPartnerActivity(PartnerActivityRequest.newBuilder().setPartnerId(partnerId.toString())
                        .setDays(days).build())
                .getOrders();
    }

    /** Боксы в продаже прямо сейчас (с остатком и не закончившимся окном выдачи). */
    public List<LiveOffer> liveOffers() {
        return boxes.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS)
                .listLiveOffers(ListLiveOffersRequest.newBuilder().setLimit(2000).build())
                .getOffersList();
    }

    public PartnerRatingResponse rating(UUID partnerId) {
        return reviews.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS)
                .getPartnerRating(PartnerRatingRequest.newBuilder().setPartnerId(partnerId.toString()).build());
    }

    @PreDestroy
    void shutdown() {
        channels.forEach(ManagedChannel::shutdown);
    }
}
