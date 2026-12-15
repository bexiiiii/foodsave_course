package kz.foodsave.posservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.Timestamp;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Приложение FoodSave внутри кассы Poster: собрать бокс из позиций смены.
 *
 * <p>Запросы приходят не от нашего клиента, а через прокси Poster, поэтому
 * вместо JWT — подпись и логин аккаунта в заголовках. Партнёр вычисляется по
 * тому же {@code account_name}, который лёг в credentials при установке.</p>
 */
@Service
public class PosterAppService {

    private static final Logger log = LoggerFactory.getLogger(PosterAppService.class);

    /** Запас на расхождение часов между Poster и нами. */
    private static final Duration SIGNATURE_TTL = Duration.ofMinutes(10);

    private final PosCredentialsRepository credentials;
    private final ObjectMapper mapper;
    private final String applicationSecret;
    private final BoxServiceGrpc.BoxServiceBlockingStub boxes;
    private final OrderServiceGrpc.OrderServiceBlockingStub orders;

    public PosterAppService(PosCredentialsRepository credentials,
                            ObjectMapper mapper,
                            @Value("${foodsave.pos.poster.application-secret:}") String applicationSecret,
                            @Value("${foodsave.grpc.client.box:localhost:9086}") String boxTarget,
                            @Value("${foodsave.grpc.client.order:localhost:9087}") String orderTarget) {
        this.credentials = credentials;
        this.mapper = mapper;
        this.applicationSecret = applicationSecret == null ? "" : applicationSecret.trim();
        ManagedChannel channel = ManagedChannelBuilder.forTarget(boxTarget).usePlaintext().build();
        this.boxes = BoxServiceGrpc.newBlockingStub(channel);
        ManagedChannel orderChannel = ManagedChannelBuilder.forTarget(orderTarget).usePlaintext().build();
        this.orders = OrderServiceGrpc.newBlockingStub(orderChannel);
    }

    // ───────────────────────────── подпись ─────────────────────────────

    /**
     * Poster подписывает проксируемый запрос: md5(url + тело + время + секрет).
     * Без совпадения подписи запрос отклоняем — иначе бокс сможет создать кто угодно,
     * зная только логин аккаунта.
     */
    public void verify(String url, String body, String time, String signature) {
        if (applicationSecret.isBlank()) {
            throw new FoodSaveException("POSTER_APP_NOT_CONFIGURED", "Приложение Poster не настроено");
        }
        if (signature == null || signature.isBlank() || time == null || time.isBlank()) {
            throw new FoodSaveException("POSTER_UNSIGNED", "Запрос без подписи Poster");
        }
        long sent;
        try {
            sent = Long.parseLong(time.trim());
        } catch (NumberFormatException e) {
            throw new FoodSaveException("POSTER_BAD_SIGNATURE", "Некорректное время запроса");
        }
        long skew = Math.abs(Instant.now().getEpochSecond() - sent);
        if (skew > SIGNATURE_TTL.toSeconds()) {
            throw new FoodSaveException("POSTER_STALE_REQUEST", "Запрос устарел");
        }
        String expected = md5(url + (body == null ? "" : body) + time.trim() + applicationSecret);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().getBytes(StandardCharsets.UTF_8))) {
            log.warn("Poster signature mismatch for {}", url);
            throw new FoodSaveException("POSTER_BAD_SIGNATURE", "Подпись Poster не сошлась");
        }
    }

    // ───────────────────────────── данные ─────────────────────────────

    public record AppContext(String partnerId, String account, boolean linked) {}

    /**
     * Приложение в кассе присылает и свои поля (например id позиции Poster),
     * которые серверу не нужны. Ломаться на них нельзя: касса обновляется
     * отдельно от бэкенда, и лишнее поле не должно мешать выпустить бокс.
     */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateBoxItem(String name, Long priceTenge, Integer quantity, String menuItemId) {}

    /** Тело запроса из кассы: цены в тенге — так их видит кассир. */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateBoxCommand(String title, String description, Long priceTenge, Integer quantity,
                                   String pickupStart, String pickupEnd, List<CreateBoxItem> items,
                                   String templateId, String imageUrl) {}

    public record CreatedBox(String id, String title, String status, long priceTenge, int quantity) {}

    public record Template(String id, String name, String description, long defaultPriceTenge,
                           int defaultQuantity, int defaultPickupDurationMinutes) {}

    public AppContext context(String account) {
        UUID partnerId = partnerOf(account);
        return new AppContext(partnerId.toString(), account, true);
    }

    public List<Template> templates(String account) {
        UUID partnerId = partnerOf(account);
        try {
            return boxes.withDeadlineAfter(5, TimeUnit.SECONDS)
                    .listBoxTemplates(kz.foodsave.proto.box.ListBoxTemplatesRequest.newBuilder()
                            .setPartnerId(partnerId.toString()).build())
                    .getTemplatesList().stream()
                    .map(t -> new Template(t.getId(), t.getName(), t.getDescription(),
                            t.getDefaultPriceCents() / 100, t.getDefaultQuantity(),
                            t.getDefaultPickupDurationMinutes()))
                    .toList();
        } catch (StatusRuntimeException e) {
            log.warn("box-service listBoxTemplates failed: {}", e.getStatus());
            throw new FoodSaveException("BOX_SERVICE_UNAVAILABLE", "Не удалось получить шаблоны");
        }
    }

    // ─────────────────────── боксы заведения ───────────────────────

    public record BoxRow(String id, String title, long priceTenge, int quantityAvailable,
                         int quantityTotal, String status, boolean hidden,
                         String pickupStart, String pickupEnd) {}

    /** Склад заведения целиком: и скрытые, и распроданные — кассир правит любой. */
    public List<BoxRow> boxes(String account) {
        UUID partnerId = partnerOf(account);
        try {
            return boxes.withDeadlineAfter(8, TimeUnit.SECONDS)
                    .listPartnerBoxes(kz.foodsave.proto.box.ListPartnerBoxesRequest.newBuilder()
                            .setPartnerId(partnerId.toString()).setIncludeHidden(true).build())
                    .getBoxesList().stream()
                    .map(b -> new BoxRow(b.getId(), b.getTitle(), b.getPriceCents() / 100,
                            b.getQuantityAvailable(), b.getQuantityTotal(), b.getStatus(), b.getHidden(),
                            iso(b.getPickupWindowStart()), iso(b.getPickupWindowEnd())))
                    .toList();
        } catch (StatusRuntimeException e) {
            log.warn("box-service listPartnerBoxes failed: {}", e.getStatus());
            throw new FoodSaveException("BOX_SERVICE_UNAVAILABLE", "Не удалось получить боксы");
        }
    }

    /** Пустые поля означают «оставить как было»: касса шлёт только изменённое. */
    public BoxRow updateBox(String account, String boxId, CreateBoxCommand command) {
        UUID partnerId = partnerOf(account);
        var builder = kz.foodsave.proto.box.UpdateBoxRequest.newBuilder()
                .setPartnerId(partnerId.toString())
                .setBoxId(boxId)
                .setTitle(command.title() == null ? "" : command.title().trim())
                .setPriceCents(command.priceTenge() == null ? 0L : command.priceTenge() * 100)
                .setQuantity(command.quantity() == null ? -1 : command.quantity());
        if (command.pickupStart() != null && !command.pickupStart().isBlank()) {
            builder.setPickupWindowStart(ts(parseInstant(command.pickupStart(), "pickupStart")));
        }
        if (command.pickupEnd() != null && !command.pickupEnd().isBlank()) {
            builder.setPickupWindowEnd(ts(parseInstant(command.pickupEnd(), "pickupEnd")));
        }
        return callBox(() -> boxes.withDeadlineAfter(8, TimeUnit.SECONDS).updateBox(builder.build()),
                "Не удалось изменить бокс");
    }

    public BoxRow setBoxHidden(String account, String boxId, boolean hidden) {
        UUID partnerId = partnerOf(account);
        return callBox(() -> boxes.withDeadlineAfter(8, TimeUnit.SECONDS).setBoxHidden(
                kz.foodsave.proto.box.SetBoxHiddenRequest.newBuilder()
                        .setPartnerId(partnerId.toString()).setBoxId(boxId).setHidden(hidden).build()),
                hidden ? "Не удалось скрыть бокс" : "Не удалось показать бокс");
    }

    public void deleteBox(String account, String boxId) {
        UUID partnerId = partnerOf(account);
        try {
            boxes.withDeadlineAfter(8, TimeUnit.SECONDS).deleteBox(
                    kz.foodsave.proto.box.DeleteBoxRequest.newBuilder()
                            .setPartnerId(partnerId.toString()).setBoxId(boxId).build());
        } catch (StatusRuntimeException e) {
            // На бокс с активными заказами сервис отвечает FAILED_PRECONDITION —
            // причину показываем кассиру как есть.
            log.warn("box-service deleteBox failed: {}", e.getStatus());
            throw new FoodSaveException("BOX_DELETE_FAILED",
                    e.getStatus().getDescription() == null
                            ? "Бокс нельзя удалить" : e.getStatus().getDescription());
        }
    }

    private BoxRow callBox(java.util.function.Supplier<kz.foodsave.proto.box.BoxResponse> call, String failure) {
        try {
            var b = call.get();
            return new BoxRow(b.getId(), b.getTitle(), b.getPriceCents() / 100,
                    b.getQuantityAvailable(), b.getQuantityTotal(), b.getStatus(), b.getHidden(),
                    iso(b.getPickupWindowStart()), iso(b.getPickupWindowEnd()));
        } catch (StatusRuntimeException e) {
            log.warn("box-service call failed: {}", e.getStatus());
            throw new FoodSaveException("BOX_UPDATE_FAILED",
                    e.getStatus().getDescription() == null ? failure : e.getStatus().getDescription());
        }
    }

    // ─────────────────────── заказы и выдача ───────────────────────

    public record OrderRow(String id, String orderNumber, String status, int quantity,
                           long totalTenge, String pickupStart, String pickupEnd, String createdAt) {}

    /** Заказы за сутки выбранной даты: кассиру нужен день, а не весь список. */
    public List<OrderRow> orders(String account, String date) {
        UUID partnerId = partnerOf(account);
        java.time.LocalDate day = parseDate(date);
        // День считаем по времени заведения: касса работает в местном времени.
        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Almaty");
        Instant from = day.atStartOfDay(zone).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(zone).toInstant();
        try {
            return orders.withDeadlineAfter(8, TimeUnit.SECONDS)
                    .getOrdersByPartner(kz.foodsave.proto.order.GetOrdersByPartnerRequest.newBuilder()
                            .setPartnerId(partnerId.toString())
                            .setFrom(ts(from)).setTo(ts(to)).build())
                    .getOrdersList().stream()
                    .map(o -> new OrderRow(o.getId(), shortNumber(o.getId()), o.getStatus().name(),
                            o.getQuantity(), o.getTotalAmountCents() / 100,
                            iso(o.getPickupWindowStart()), iso(o.getPickupWindowEnd()),
                            iso(o.getCreatedAt())))
                    .toList();
        } catch (StatusRuntimeException e) {
            log.warn("order-service getOrdersByPartner failed: {}", e.getStatus());
            throw new FoodSaveException("ORDER_SERVICE_UNAVAILABLE", "Не удалось получить заказы");
        }
    }

    public record PickupResult(String orderId, String orderNumber, String status) {}

    /** Что кассир видит до выдачи: какой бокс, сколько штук и на какую сумму. */
    public record PickupPreview(String orderId, String orderNumber, String status, int quantity,
                                long totalTenge, String boxTitle, String boxImageUrl,
                                List<String> items, String pickupStart, String pickupEnd) {}

    /**
     * Проверка кода без выдачи.
     *
     * <p>Раньше касса выдавала заказ сразу после ввода кода, и кассир не видел,
     * что именно отдаёт. Теперь сначала показываем бокс и состав, а выдача —
     * отдельным подтверждением.</p>
     */
    public PickupPreview lookup(String account, String code) {
        UUID partnerId = partnerOf(account);
        if (code == null || code.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Введите код выдачи");
        }
        try {
            var check = orders.withDeadlineAfter(8, TimeUnit.SECONDS).validateOrderCode(
                    kz.foodsave.proto.order.ValidateOrderCodeRequest.newBuilder()
                            .setOrderCode(code.trim().toUpperCase())
                            .setActorPartnerId(partnerId.toString()).build());
            if (!check.getValid()) {
                throw new FoodSaveException("PICKUP_CODE_INVALID",
                        check.getErrorMessage().isBlank() ? "Код не подошёл" : check.getErrorMessage());
            }
            var order = orders.withDeadlineAfter(8, TimeUnit.SECONDS).getOrder(
                    kz.foodsave.proto.order.GetOrderRequest.newBuilder()
                            .setId(check.getOrderId()).build());
            if (!partnerId.toString().equals(order.getPartnerId())) {
                throw new FoodSaveException("FORBIDDEN", "Заказ другого заведения");
            }
            return new PickupPreview(order.getId(), shortNumber(order.getId()),
                    order.getStatus().name(), order.getQuantity(),
                    order.getTotalAmountCents() / 100,
                    boxTitleOf(order.getBoxId()), boxImageOf(order.getBoxId()),
                    boxItemsOf(order.getBoxId()),
                    iso(order.getPickupWindowStart()), iso(order.getPickupWindowEnd()));
        } catch (StatusRuntimeException e) {
            log.warn("order-service lookup failed: {}", e.getStatus());
            throw new FoodSaveException("PICKUP_LOOKUP_FAILED",
                    e.getStatus().getDescription() == null
                            ? "Не удалось найти заказ" : e.getStatus().getDescription());
        }
    }

    /**
     * Состав бокса нужен кассиру, но заказ важнее описания: если box-service
     * не ответил, выдаём заказ без подробностей, а не роняем экран.
     */
    private kz.foodsave.proto.box.BoxTitle boxTitle(String boxId) {
        if (boxId == null || boxId.isBlank()) return null;
        try {
            var response = boxes.withDeadlineAfter(5, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder()
                            .addBoxIds(boxId).build());
            return response.getTitlesCount() == 0 ? null : response.getTitles(0);
        } catch (StatusRuntimeException e) {
            log.warn("box-service getBoxTitles failed: {}", e.getStatus());
            return null;
        }
    }

    private String boxTitleOf(String boxId) {
        var t = boxTitle(boxId);
        return t == null || t.getTitle().isBlank() ? null : t.getTitle();
    }

    private String boxImageOf(String boxId) {
        var t = boxTitle(boxId);
        return t == null || t.getImageUrl().isBlank() ? null : t.getImageUrl();
    }

    private List<String> boxItemsOf(String boxId) {
        var t = boxTitle(boxId);
        if (t == null) return List.of();
        return t.getItemsList().stream()
                .map(i -> i.getQuantity() > 1 ? i.getName() + " × " + i.getQuantity() : i.getName())
                .toList();
    }

    /**
     * Выдача по коду: сначала проверяем код (он принадлежит этому заведению и ещё
     * не использован), затем подтверждаем выдачу.
     */
    public PickupResult pickup(String account, String code) {
        UUID partnerId = partnerOf(account);
        if (code == null || code.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Введите код выдачи");
        }
        try {
            var check = orders.withDeadlineAfter(8, TimeUnit.SECONDS).validateOrderCode(
                    kz.foodsave.proto.order.ValidateOrderCodeRequest.newBuilder()
                            .setOrderCode(code.trim().toUpperCase())
                            .setActorPartnerId(partnerId.toString()).build());
            if (!check.getValid()) {
                throw new FoodSaveException("PICKUP_CODE_INVALID",
                        check.getErrorMessage().isBlank() ? "Код не подошёл" : check.getErrorMessage());
            }
            var confirmed = orders.withDeadlineAfter(8, TimeUnit.SECONDS).confirmPickup(
                    kz.foodsave.proto.order.ConfirmPickupRequest.newBuilder()
                            .setOrderId(check.getOrderId())
                            .setActorPartnerId(partnerId.toString()).build());
            return new PickupResult(confirmed.getId(), shortNumber(confirmed.getId()),
                    confirmed.getStatus().name());
        } catch (StatusRuntimeException e) {
            log.warn("order-service pickup failed: {}", e.getStatus());
            throw new FoodSaveException("PICKUP_FAILED",
                    e.getStatus().getDescription() == null
                            ? "Не удалось выдать заказ" : e.getStatus().getDescription());
        }
    }

    /** Кассиру привычнее короткий номер, а не uuid целиком. */
    private static String shortNumber(String orderId) {
        return orderId == null || orderId.length() < 8 ? orderId
                : orderId.substring(0, 8).toUpperCase();
    }

    private static java.time.LocalDate parseDate(String date) {
        if (date == null || date.isBlank()) return java.time.LocalDate.now(java.time.ZoneId.of("Asia/Almaty"));
        try {
            return java.time.LocalDate.parse(date.trim());
        } catch (Exception e) {
            throw new FoodSaveException("BAD_REQUEST", "Дата должна быть в формате ГГГГ-ММ-ДД");
        }
    }

    private static String iso(Timestamp ts) {
        if (ts == null || ts.getSeconds() == 0) return null;
        return Instant.ofEpochSecond(ts.getSeconds(), ts.getNanos()).toString();
    }

    public CreatedBox createBox(String account, CreateBoxCommand command) {
        UUID partnerId = partnerOf(account);
        Instant start = parseInstant(command.pickupStart(), "pickupStart");
        Instant end = parseInstant(command.pickupEnd(), "pickupEnd");
        if (!end.isAfter(start)) {
            throw new FoodSaveException("BAD_REQUEST", "Окно выдачи задом наперёд");
        }
        int quantity = command.quantity() == null ? 1 : Math.max(1, command.quantity());
        long priceCents = (command.priceTenge() == null ? 0L : command.priceTenge()) * 100;

        try {
            kz.foodsave.proto.box.BoxResponse created;
            if (command.templateId() != null && !command.templateId().isBlank()) {
                created = boxes.withDeadlineAfter(8, TimeUnit.SECONDS).createBoxFromTemplate(
                        kz.foodsave.proto.box.CreateBoxFromTemplateRequest.newBuilder()
                                .setPartnerId(partnerId.toString())
                                .setTemplateId(command.templateId())
                                .setPriceCents(priceCents)
                                .setQuantity(quantity)
                                .setPickupWindowStart(ts(start))
                                .setPickupWindowEnd(ts(end))
                                .build());
            } else {
                if (command.title() == null || command.title().isBlank()) {
                    throw new FoodSaveException("BAD_REQUEST", "У бокса должно быть название");
                }
                var builder = kz.foodsave.proto.box.CreateBoxRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .setTitle(command.title().trim())
                        .setDescription(command.description() == null ? "" : command.description().trim())
                        .setPriceCents(priceCents)
                        .setQuantity(quantity)
                        .setPickupWindowStart(ts(start))
                        .setPickupWindowEnd(ts(end))
                        .setImageUrl(command.imageUrl() == null ? "" : command.imageUrl().trim());
                if (command.items() != null) {
                    for (CreateBoxItem item : command.items()) {
                        if (item.name() == null || item.name().isBlank()) continue;
                        builder.addItems(kz.foodsave.proto.box.CreateBoxItem.newBuilder()
                                .setName(item.name().trim())
                                .setPriceCents((item.priceTenge() == null ? 0L : item.priceTenge()) * 100)
                                .setQuantity(item.quantity() == null ? 1 : Math.max(1, item.quantity()))
                                .setMenuItemId(item.menuItemId() == null ? "" : item.menuItemId())
                                .build());
                    }
                }
                created = boxes.withDeadlineAfter(8, TimeUnit.SECONDS).createBox(builder.build());
            }
            return new CreatedBox(created.getId(), created.getTitle(), created.getStatus(),
                    created.getPriceCents() / 100, created.getQuantityAvailable());
        } catch (StatusRuntimeException e) {
            log.warn("box-service createBox failed: {}", e.getStatus());
            throw new FoodSaveException("BOX_CREATE_FAILED",
                    "Не удалось создать бокс: " + e.getStatus().getDescription());
        }
    }

    // ───────────────────────────── helpers ─────────────────────────────

    /** Заведение ищем по логину аккаунта, сохранённому при установке приложения. */
    private UUID partnerOf(String account) {
        String acc = account == null ? "" : account.trim();
        if (acc.isBlank()) {
            throw new FoodSaveException("POSTER_NO_ACCOUNT", "Poster не передал аккаунт");
        }
        for (PosCredentials c : credentials.findAll()) {
            if (!"poster".equalsIgnoreCase(c.getAdapterName()) || !c.isActive()) continue;
            try {
                JsonNode node = mapper.readTree(c.getCredentials());
                if (acc.equalsIgnoreCase(node.path("account_name").asText(""))) {
                    return c.getPartnerId();
                }
            } catch (Exception ignored) {
                // Кривые credentials соседнего заведения не должны рушить поиск.
            }
        }
        throw new FoodSaveException("POSTER_NOT_LINKED",
                "Касса не привязана к заведению FoodSave. Подключите Poster в приложении FoodSave Partner.");
    }

    private static Instant parseInstant(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Не передано поле " + field);
        }
        try {
            return Instant.parse(value.trim());
        } catch (Exception e) {
            throw new FoodSaveException("BAD_REQUEST", "Поле " + field + " должно быть в формате ISO-8601");
        }
    }

    private static Timestamp ts(Instant i) {
        return Timestamp.newBuilder().setSeconds(i.getEpochSecond()).setNanos(i.getNano()).build();
    }

    private static String md5(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }
}
