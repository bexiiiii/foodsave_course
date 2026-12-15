package kz.foodsave.boxservice.grpc;

import com.google.protobuf.Timestamp;
import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.boxservice.application.BoxService;
import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.proto.box.BoxResponse;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.box.BoxesResponse;
import kz.foodsave.proto.box.GetBoxRequest;
import kz.foodsave.proto.box.GetBoxesByPartnerRequest;
import kz.foodsave.proto.box.ReleaseBoxRequest;
import kz.foodsave.proto.box.ReleaseBoxResponse;
import kz.foodsave.proto.box.ReserveBoxRequest;
import kz.foodsave.proto.box.ReserveBoxResponse;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class BoxGrpcService extends BoxServiceGrpc.BoxServiceImplBase {

    private final BoxService boxes;
    private final kz.foodsave.boxservice.application.BoxTemplateService templates;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public BoxGrpcService(BoxService boxes, kz.foodsave.boxservice.application.BoxTemplateService templates,
                          org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.boxes = boxes;
        this.templates = templates;
        this.jdbc = jdbc;
    }

    /** То, что покупатель сейчас может забронировать: в наличии, не скрыто, окно не кончилось, есть точка. */
    @Override
    public void listLiveOffers(kz.foodsave.proto.box.ListLiveOffersRequest req,
                               StreamObserver<kz.foodsave.proto.box.LiveOffersResponse> obs) {
        int limit = req.getLimit() <= 0 ? 500 : Math.min(req.getLimit(), 2000);
        var out = kz.foodsave.proto.box.LiveOffersResponse.newBuilder();
        jdbc.query("""
                SELECT id, partner_id, title, partner_name, price, original_price, quantity_available,
                       pickup_window_start, pickup_window_end, food_categories,
                       ST_Y(geo_point::geometry) AS lat, ST_X(geo_point::geometry) AS lng
                  FROM boxes.boxes
                 WHERE status = 'AVAILABLE' AND NOT hidden AND quantity_available > 0
                   AND pickup_window_end > now() AND geo_point IS NOT NULL
                 ORDER BY pickup_window_end
                 LIMIT ?
                """, rs -> {
            java.math.BigDecimal price = rs.getBigDecimal("price");
            java.math.BigDecimal orig = rs.getBigDecimal("original_price");
            var offer = kz.foodsave.proto.box.LiveOffer.newBuilder()
                    .setBoxId(rs.getString("id"))
                    .setPartnerId(rs.getString("partner_id"))
                    .setTitle(rs.getString("title") == null ? "" : rs.getString("title"))
                    .setPartnerName(rs.getString("partner_name") == null ? "" : rs.getString("partner_name"))
                    .setPriceCents(price == null ? 0L : price.movePointRight(2).longValue())
                    .setOriginalPriceCents(orig == null ? 0L : orig.movePointRight(2).longValue())
                    .setQuantityAvailable(rs.getInt("quantity_available"))
                    .setPickupWindowEnd(toTs(rs.getTimestamp("pickup_window_end").toInstant()))
                    .setLatitude(rs.getDouble("lat"))
                    .setLongitude(rs.getDouble("lng"));
            java.sql.Timestamp start = rs.getTimestamp("pickup_window_start");
            if (start != null) offer.setPickupWindowStart(toTs(start.toInstant()));
            java.sql.Array cats = rs.getArray("food_categories");
            if (cats != null) {
                for (Object c : (Object[]) cats.getArray()) if (c != null) offer.addFoodCategories(c.toString());
            }
            out.addOffers(offer);
        }, limit);
        obs.onNext(out.build());
        obs.onCompleted();
    }

    @Override
    /**
     * Отдаёт бокс только если он сейчас доступен покупателю: сюда приходит
     * boxId прямо из запроса пользователя (корзина), поэтому снимать проверку
     * видимости нельзя — иначе черновик или скрытый бокс можно прочитать,
     * просто подставив его id.
     *
     * <p>Названия уже купленных боксов берутся отдельной ручкой
     * {@link #getBoxTitles}, куда идентификаторы приходят из собственных
     * заказов вызывающего, а не из пользовательского ввода.</p>
     */
    public void getBox(GetBoxRequest req, StreamObserver<BoxResponse> obs) {
        try {
            obs.onNext(toProto(boxes.publicById(UUID.fromString(req.getBoxId()))));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    private static com.google.protobuf.Timestamp titleTs(java.time.Instant at) {
        return com.google.protobuf.Timestamp.newBuilder().setSeconds(at.getEpochSecond()).setNanos(at.getNano()).build();
    }

    @Override
    public void reserveBox(ReserveBoxRequest req, StreamObserver<ReserveBoxResponse> obs) {
        try {
            BoxService.ReserveResult r = boxes.reserve(
                    UUID.fromString(req.getBoxId()),
                    UUID.fromString(req.getOrderId()),
                    req.getQuantity());
            obs.onNext(ReserveBoxResponse.newBuilder()
                    .setSuccess(r.success())
                    .setRemainingQuantity(r.remainingQuantity())
                    .setErrorMessage(r.error() == null ? "" : r.error())
                    .build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void releaseBox(ReleaseBoxRequest req, StreamObserver<ReleaseBoxResponse> obs) {
        boolean ok = boxes.release(UUID.fromString(req.getBoxId()),
                UUID.fromString(req.getOrderId()), req.getQuantity());
        obs.onNext(ReleaseBoxResponse.newBuilder().setSuccess(ok).build());
        obs.onCompleted();
    }

    @Override
    public void getBoxesByPartner(GetBoxesByPartnerRequest req, StreamObserver<BoxesResponse> obs) {
        BoxesResponse.Builder b = BoxesResponse.newBuilder();
        boxes.listByPartner(UUID.fromString(req.getPartnerId()), req.getIncludeUnavailable())
                .forEach(box -> b.addBoxes(toProto(box)));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    /**
     * Только название и картинка — ровно то, чем подписывают строку истории
     * заказов. Проверки видимости здесь нет намеренно: подписывать нужно и
     * распроданный бокс, и бокс закрытого заведения. Идентификаторы сюда
     * приходят из заказов вызывающего, а не из пользовательского ввода,
     * поэтому подобрать чужой id этой ручкой нельзя.
     */
    @Override
    public void getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest req,
                             StreamObserver<kz.foodsave.proto.box.BoxTitlesResponse> obs) {
        kz.foodsave.proto.box.BoxTitlesResponse.Builder response =
                kz.foodsave.proto.box.BoxTitlesResponse.newBuilder();
        for (String raw : req.getBoxIdsList()) {
            try {
                // byId сам подгружает состав внутри транзакции.
                Box box = boxes.byId(UUID.fromString(raw));
                kz.foodsave.proto.box.BoxTitle.Builder title = kz.foodsave.proto.box.BoxTitle.newBuilder()
                        .setBoxId(box.getId().toString())
                        .setTitle(box.getTitle() == null ? "" : box.getTitle())
                        .setImageUrl(box.getImageUrl() == null ? "" : box.getImageUrl())
                        .setDescription(box.getDescription() == null ? "" : box.getDescription())
                        .setPartnerId(box.getPartnerId().toString())
                        .addAllFoodCategories(box.getFoodCategories());
                if (box.getPickupWindowStart() != null) title.setPickupWindowStart(titleTs(box.getPickupWindowStart()));
                if (box.getPickupWindowEnd() != null) title.setPickupWindowEnd(titleTs(box.getPickupWindowEnd()));
                for (var item : box.getItems()) {
                    title.addItems(kz.foodsave.proto.box.BoxItemLine.newBuilder()
                            .setName(item.getNameSnapshot() == null ? "" : item.getNameSnapshot())
                            .setQuantity(item.getQuantity())
                            .build());
                }
                response.addTitles(title.build());
            } catch (IllegalArgumentException | NotFoundException e) {
                // Удалённый или битый id пропускаем: строка просто останется без подписи.
            }
        }
        obs.onNext(response.build());
        obs.onCompleted();
    }

    @Override
    public void countAvailableBoxes(kz.foodsave.proto.box.PartnerBoxCountsRequest req,
                                    StreamObserver<kz.foodsave.proto.box.PartnerBoxCountsResponse> obs) {
        try {
            java.util.List<UUID> ids = req.getPartnerIdsList().stream().map(UUID::fromString).toList();
            var b = kz.foodsave.proto.box.PartnerBoxCountsResponse.newBuilder();
            for (Object[] row : boxes.countAvailable(ids)) {
                java.math.BigDecimal min = row[3] == null ? java.math.BigDecimal.ZERO
                        : new java.math.BigDecimal(row[3].toString());
                b.addCounts(kz.foodsave.proto.box.PartnerBoxCount.newBuilder()
                        .setPartnerId(row[0].toString())
                        .setBoxes(((Number) row[1]).intValue())
                        .setQuantity(((Number) row[2]).intValue())
                        .setMinPriceCents(min.movePointRight(2).longValue())
                        .setCoverImageUrl(row[4] == null ? "" : row[4].toString())
                        .build());
            }
            obs.onNext(b.build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription("invalid partner id").asRuntimeException());
        }
    }

    /**
     * Бокс, собранный в кассе Poster. Партнёр здесь уже определён вызывающим
     * сервисом по подписанному запросу от Poster, поэтому JWT тут нет —
     * снаружи этот метод недоступен, gRPC слушает только внутреннюю сеть.
     */
    @Override
    public void createBox(kz.foodsave.proto.box.CreateBoxRequest req, StreamObserver<BoxResponse> obs) {
        try {
            java.util.List<BoxDtos.BoxItemRequest> items = req.getItemsList().stream()
                    .map(i -> new BoxDtos.BoxItemRequest(
                            i.getMenuItemId().isBlank() ? null : UUID.fromString(i.getMenuItemId()),
                            i.getName(),
                            java.math.BigDecimal.valueOf(i.getPriceCents()).movePointLeft(2),
                            Math.max(1, i.getQuantity())))
                    .toList();
            BoxDtos.CreateBoxRequest create = new BoxDtos.CreateBoxRequest(
                    req.getTitle(),
                    req.getDescription().isBlank() ? null : req.getDescription(),
                    java.math.BigDecimal.valueOf(req.getPriceCents()).movePointLeft(2),
                    req.getQuantity(),
                    fromTs(req.getPickupWindowStart()),
                    fromTs(req.getPickupWindowEnd()),
                    null, null,
                    req.getImageUrl().isBlank() ? null : req.getImageUrl(),
                    items.isEmpty() ? null : items,
                    null);
            obs.onNext(toProto(boxes.create(UUID.fromString(req.getPartnerId()), create)));
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(String.valueOf(e.getMessage()))
                    .asRuntimeException());
        } catch (RuntimeException e) {
            obs.onError(Status.INTERNAL.withDescription(String.valueOf(e.getMessage())).asRuntimeException());
        }
    }

    /** Шаблоны заведения — их показывает приложение в кассе. */
    @Override
    public void listBoxTemplates(kz.foodsave.proto.box.ListBoxTemplatesRequest req,
                                 StreamObserver<kz.foodsave.proto.box.BoxTemplatesResponse> obs) {
        try {
            var list = templates.list(UUID.fromString(req.getPartnerId()), false).stream()
                    .map(t -> kz.foodsave.proto.box.BoxTemplateResponse.newBuilder()
                            .setId(t.getId().toString())
                            .setName(t.getName() == null ? "" : t.getName())
                            .setDescription(t.getDescription() == null ? "" : t.getDescription())
                            .setDefaultPriceCents(t.getDefaultPrice() == null ? 0L
                                    : t.getDefaultPrice().movePointRight(2).longValueExact())
                            .setDefaultQuantity(t.getDefaultQuantity())
                            .setDefaultPickupDurationMinutes(t.getDefaultPickupDurationMinutes())
                            .build())
                    .toList();
            obs.onNext(kz.foodsave.proto.box.BoxTemplatesResponse.newBuilder()
                    .addAllTemplates(list).build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void createBoxFromTemplate(kz.foodsave.proto.box.CreateBoxFromTemplateRequest req,
                                      StreamObserver<BoxResponse> obs) {
        try {
            java.math.BigDecimal price = req.getPriceCents() <= 0 ? null
                    : java.math.BigDecimal.valueOf(req.getPriceCents()).movePointLeft(2);
            Integer quantity = req.getQuantity() <= 0 ? null : req.getQuantity();
            Box created = templates.createBox(
                    UUID.fromString(req.getPartnerId()),
                    UUID.fromString(req.getTemplateId()),
                    null, price, quantity,
                    fromTs(req.getPickupWindowStart()),
                    fromTs(req.getPickupWindowEnd()));
            obs.onNext(toProto(created));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(String.valueOf(e.getMessage()))
                    .asRuntimeException());
        } catch (RuntimeException e) {
            obs.onError(Status.INTERNAL.withDescription(String.valueOf(e.getMessage())).asRuntimeException());
        }
    }

    /** Склад заведения: касса показывает и скрытые, и распроданные боксы. */
    @Override
    public void listPartnerBoxes(kz.foodsave.proto.box.ListPartnerBoxesRequest req,
                                 StreamObserver<BoxesResponse> obs) {
        try {
            var list = boxes.listByPartner(UUID.fromString(req.getPartnerId()), req.getIncludeHidden())
                    .stream().map(BoxGrpcService::toProto).toList();
            obs.onNext(BoxesResponse.newBuilder().addAllBoxes(list).build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void updateBox(kz.foodsave.proto.box.UpdateBoxRequest req, StreamObserver<BoxResponse> obs) {
        try {
            // Пустые поля означают «не трогать»: касса шлёт только изменённое.
            BoxDtos.UpdateBoxRequest update = new BoxDtos.UpdateBoxRequest(
                    null,
                    req.getTitle().isBlank() ? null : req.getTitle(),
                    null,
                    req.getPriceCents() <= 0 ? null
                            : java.math.BigDecimal.valueOf(req.getPriceCents()).movePointLeft(2),
                    req.getQuantity() < 0 ? null : req.getQuantity(),
                    req.hasPickupWindowStart() ? fromTs(req.getPickupWindowStart()) : null,
                    req.hasPickupWindowEnd() ? fromTs(req.getPickupWindowEnd()) : null,
                    null, null, null, null, null);
            obs.onNext(toProto(boxes.update(UUID.fromString(req.getPartnerId()),
                    UUID.fromString(req.getBoxId()), update)));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(String.valueOf(e.getMessage()))
                    .asRuntimeException());
        } catch (RuntimeException e) {
            obs.onError(Status.INTERNAL.withDescription(String.valueOf(e.getMessage())).asRuntimeException());
        }
    }

    @Override
    public void setBoxHidden(kz.foodsave.proto.box.SetBoxHiddenRequest req, StreamObserver<BoxResponse> obs) {
        try {
            UUID partner = UUID.fromString(req.getPartnerId());
            UUID box = UUID.fromString(req.getBoxId());
            Box result = req.getHidden() ? boxes.hide(partner, box) : boxes.show(partner, box);
            obs.onNext(toProto(result));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            obs.onError(Status.INTERNAL.withDescription(String.valueOf(e.getMessage())).asRuntimeException());
        }
    }

    @Override
    public void deleteBox(kz.foodsave.proto.box.DeleteBoxRequest req,
                          StreamObserver<kz.foodsave.proto.box.DeleteBoxResponse> obs) {
        try {
            boxes.delete(UUID.fromString(req.getPartnerId()), UUID.fromString(req.getBoxId()));
            obs.onNext(kz.foodsave.proto.box.DeleteBoxResponse.newBuilder().setDeleted(true).build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            // Бокс с активными заказами удалять нельзя — сервис бросает доменную ошибку.
            obs.onError(Status.FAILED_PRECONDITION.withDescription(String.valueOf(e.getMessage()))
                    .asRuntimeException());
        }
    }

    private static Instant fromTs(Timestamp ts) {
        return Instant.ofEpochSecond(ts.getSeconds(), ts.getNanos());
    }

    private static BoxResponse toProto(Box b) {
        long priceCents = b.getPrice() == null ? 0L : b.getPrice().movePointRight(2).longValueExact();
        return BoxResponse.newBuilder()
                .setId(b.getId().toString())
                .setPartnerId(b.getPartnerId().toString())
                .setTitle(b.getTitle() == null ? "" : b.getTitle())
                .setPriceCents(priceCents)
                .setQuantityAvailable(b.getQuantityAvailable())
                .setPickupWindowStart(toTs(b.getPickupWindowStart()))
                .setPickupWindowEnd(toTs(b.getPickupWindowEnd()))
                .setStatus(b.getStatus().name())
                .setImageUrl(b.getImageUrl() == null ? "" : b.getImageUrl())
                .setQuantityTotal(b.getQuantityTotal())
                .setHidden(b.isHidden())
                .build();
    }

    private static Timestamp toTs(Instant i) {
        if (i == null) return Timestamp.getDefaultInstance();
        return Timestamp.newBuilder().setSeconds(i.getEpochSecond()).setNanos(i.getNano()).build();
    }
}
