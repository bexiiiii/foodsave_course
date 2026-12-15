package kz.foodsave.partnerservice.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.partnerservice.application.PartnerService;
import kz.foodsave.partnerservice.domain.Partner;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import kz.foodsave.proto.partner.CategorySlugsRequest;
import kz.foodsave.proto.partner.ClosedPartnersRequest;
import kz.foodsave.proto.partner.CommissionRateResponse;
import kz.foodsave.proto.partner.PartnerCategories;
import kz.foodsave.proto.partner.PartnerCategoriesResponse;
import kz.foodsave.proto.partner.PartnerIdsRequest;
import kz.foodsave.proto.partner.PartnerIdsResponse;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.GetPartnersByCityRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import kz.foodsave.proto.partner.PartnersResponse;
import kz.foodsave.proto.partner.UpdateStatusRequest;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class PartnerGrpcService extends PartnerServiceGrpc.PartnerServiceImplBase {

    private static final BigDecimal DEFAULT_COMMISSION = new BigDecimal("15.00");

    private final PartnerService partners;
    private final EntityManager em;
    private final kz.foodsave.partnerservice.application.OpenStatusService openStatus;
    private final kz.foodsave.partnerservice.domain.PartnerStaffRepository staff;
    private final kz.foodsave.partnerservice.domain.AvailabilityRepos.HoursRepo hours;

    public PartnerGrpcService(PartnerService partners, EntityManager em,
                              kz.foodsave.partnerservice.application.OpenStatusService openStatus,
                              kz.foodsave.partnerservice.domain.PartnerStaffRepository staff,
                              kz.foodsave.partnerservice.domain.AvailabilityRepos.HoursRepo hours) {
        this.hours = hours;
        this.partners = partners;
        this.em = em;
        this.staff = staff;
        this.openStatus = openStatus;
    }

    /**
     * Категории заведений по их id. Нужны box-service для фасетов поиска:
     * читать partners.partner_categories напрямую он не может — у сервисов
     * разные базы, кросс-схемный SQL падает с 42P01.
     */
    @Override
    public void getPartnerCategories(PartnerIdsRequest req, StreamObserver<PartnerCategoriesResponse> obs) {
        try {
            PartnerCategoriesResponse.Builder out = PartnerCategoriesResponse.newBuilder();
            if (req.getPartnerIdsCount() > 0) {
                List<UUID> ids = new ArrayList<>(req.getPartnerIdsCount());
                for (String raw : req.getPartnerIdsList()) ids.add(UUID.fromString(raw));

                Query q = em.createNativeQuery(
                        "SELECT partner_id, category_slug FROM partners.partner_categories WHERE partner_id IN (:ids)");
                q.setParameter("ids", ids);
                @SuppressWarnings("unchecked")
                List<Object[]> rows = q.getResultList();

                Map<String, List<String>> byPartner = new LinkedHashMap<>();
                for (Object[] row : rows) {
                    byPartner.computeIfAbsent(String.valueOf(row[0]), k -> new ArrayList<>())
                            .add((String) row[1]);
                }
                byPartner.forEach((partnerId, slugs) -> out.addPartners(
                        PartnerCategories.newBuilder().setPartnerId(partnerId).addAllCategorySlugs(slugs)));
            }
            obs.onNext(out.build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    /**
     * Заведения, которые сейчас закрыты: приём заказов выключен, стоит праздник
     * или текущее время вне рабочего графика. Расписание живёт в базе
     * partner-service, поэтому решение принимается здесь, а не в box-service.
     */
    @Override
    public void getClosedPartnerIds(ClosedPartnersRequest req, StreamObserver<PartnerIdsResponse> obs) {
        try {
            PartnerIdsResponse.Builder out = PartnerIdsResponse.newBuilder();
            if (req.getPartnerIdsCount() > 0) {
                List<UUID> ids = new ArrayList<>(req.getPartnerIdsCount());
                for (String raw : req.getPartnerIdsList()) ids.add(UUID.fromString(raw));

                for (UUID id : openStatus.closedAmong(ids)) out.addPartnerIds(id.toString());
            }
            obs.onNext(out.build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    /** Обратное направление: какие заведения относятся к выбранным категориям. */
    @Override
    public void getPartnerIdsByCategories(CategorySlugsRequest req, StreamObserver<PartnerIdsResponse> obs) {
        try {
            PartnerIdsResponse.Builder out = PartnerIdsResponse.newBuilder();
            if (req.getCategorySlugsCount() > 0) {
                Query q = em.createNativeQuery(
                        "SELECT DISTINCT partner_id FROM partners.partner_categories WHERE category_slug IN (:slugs)");
                q.setParameter("slugs", req.getCategorySlugsList());
                @SuppressWarnings("unchecked")
                List<Object> rows = q.getResultList();
                for (Object row : rows) out.addPartnerIds(String.valueOf(row));
            }
            obs.onNext(out.build());
            obs.onCompleted();
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    /** Владелец и активные сотрудники — получатели пушей «Новый заказ» и «Заказ отменён». */
    /** График заведения по дням недели. Время — строкой «HH:mm»: у типа time нет часового пояса. */
    @Override
    public void getPartnerHours(GetPartnerRequest req,
                                StreamObserver<kz.foodsave.proto.partner.PartnerHoursResponse> obs) {
        try {
            var response = kz.foodsave.proto.partner.PartnerHoursResponse.newBuilder();
            for (var row : hours.findRawByPartner(UUID.fromString(req.getId()))) {
                response.addDays(kz.foodsave.proto.partner.PartnerDayHours.newBuilder()
                        .setDayOfWeek(row.getDayOfWeek())
                        .setWorking(row.getWorking())
                        .setOpenTime(row.getOpenTime() == null ? "" : row.getOpenTime())
                        .setCloseTime(row.getCloseTime() == null ? "" : row.getCloseTime())
                        .build());
            }
            obs.onNext(response.build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public void getPartnerMembers(GetPartnerRequest req,
                                  StreamObserver<kz.foodsave.proto.partner.PartnerMembersResponse> obs) {
        try {
            UUID partnerId = UUID.fromString(req.getId());
            Partner p = partners.byId(partnerId);
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
            if (p.getKeycloakUserId() != null) ids.add(p.getKeycloakUserId().toString());
            staff.findByPartnerIdAndActiveTrue(partnerId).forEach(s -> ids.add(s.getKeycloakUserId().toString()));
            obs.onNext(kz.foodsave.proto.partner.PartnerMembersResponse.newBuilder().addAllKeycloakUserIds(ids).build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void getPartner(GetPartnerRequest req, StreamObserver<PartnerResponse> obs) {
        try {
            obs.onNext(toProto(partners.byId(UUID.fromString(req.getId()))));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void getPartnerByKeycloakUserId(
            kz.foodsave.proto.partner.GetByKeycloakUserIdRequest req,
            StreamObserver<PartnerResponse> obs) {
        try {
            obs.onNext(toProto(partners.byKeycloakId(UUID.fromString(req.getKeycloakUserId()))));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void getPartnersByCity(GetPartnersByCityRequest req, StreamObserver<PartnersResponse> obs) {
        PartnersResponse.Builder b = PartnersResponse.newBuilder();
        // Пустой city_id — все активные заведения (сканы автоматизаций админки).
        (req.getCityId().isBlank() ? partners.findAllActive() : partners.findActiveByCity(UUID.fromString(req.getCityId())))
                .forEach(p -> b.addPartners(toProto(p)));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void updatePartnerStatus(UpdateStatusRequest req, StreamObserver<PartnerResponse> obs) {
        UUID id = UUID.fromString(req.getId());
        Partner p = switch (req.getNewStatus()) {
            case ACTIVE -> partners.approve(id);
            case REJECTED -> partners.reject(id, req.getReason());
            case SUSPENDED -> partners.suspend(id);
            default -> {
                obs.onError(Status.INVALID_ARGUMENT.withDescription("unsupported status").asRuntimeException());
                yield null;
            }
        };
        if (p == null) return;
        obs.onNext(toProto(p));
        obs.onCompleted();
    }

    @Override
    public void getPartnerCommissionRate(GetPartnerRequest req, StreamObserver<CommissionRateResponse> obs) {
        Partner p = partners.byId(UUID.fromString(req.getId()));
        BigDecimal override = p.getCommissionRateOverride();
        BigDecimal rate = override != null ? override : DEFAULT_COMMISSION;
        obs.onNext(CommissionRateResponse.newBuilder()
                .setRatePercent(rate.doubleValue())
                .setIsOverride(override != null)
                .build());
        obs.onCompleted();
    }

    private static PartnerResponse toProto(Partner p) {
        PartnerResponse.Builder b = PartnerResponse.newBuilder()
                .setId(p.getId().toString())
                .setKeycloakUserId(p.getKeycloakUserId().toString())
                .setFoodsaveId(p.getFoodsaveId() == null ? "" : p.getFoodsaveId())
                .setName(p.getName() == null ? "" : p.getName())
                .setSlug(p.getSlug() == null ? "" : p.getSlug())
                .setCityId(p.getCityId() == null ? "" : p.getCityId().toString())
                .setCategoryId(p.getCategoryId() == null ? "" : p.getCategoryId().toString())
                .setStatus(kz.foodsave.proto.partner.PartnerStatus.valueOf(p.getStatus().name()))
                .setLocale(p.getLocale() == null ? "" : p.getLocale())
                .setPosType(p.getPosType() == null ? "" : p.getPosType())
                .setAddress(p.getAddress() == null ? "" : p.getAddress())
                .setLogoUrl(p.getLogoUrl() == null ? "" : p.getLogoUrl())
                .setIsActive(p.isActive());
        if (p.getLatitude() != null) b.setLatitude(p.getLatitude().doubleValue());
        if (p.getLongitude() != null) b.setLongitude(p.getLongitude().doubleValue());
        return b.build();
    }
}
