package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.application.BoxService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/boxes")
@Tag(name = "Boxes")
public class BoxController {

    private final BoxService boxes;
    private final kz.foodsave.boxservice.application.BoxEnricher enricher;

    public BoxController(BoxService boxes, kz.foodsave.boxservice.application.BoxEnricher enricher) {
        this.boxes = boxes;
        this.enricher = enricher;
    }

    @Operation(summary = "Create a box")
    @PostMapping
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<BoxDtos.BoxResponse> create(@Valid @RequestBody BoxDtos.CreateBoxRequest req) {
        return ResponseEntity.ok(BoxDtos.BoxResponse.from(boxes.create(currentPartnerId(), req)));
    }

    @Operation(summary = "Update a box")
    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<BoxDtos.BoxResponse> update(@PathVariable UUID id,
                                                      @Valid @RequestBody BoxDtos.UpdateBoxRequest req) {
        return ResponseEntity.ok(BoxDtos.BoxResponse.from(boxes.update(currentPartnerId(), id, req)));
    }

    @Operation(summary = "Patch quantity")
    @PatchMapping("/{id}/quantity")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<BoxDtos.BoxResponse> patchQuantity(@PathVariable UUID id,
                                                             @Valid @RequestBody BoxDtos.QuantityPatchRequest req) {
        return ResponseEntity.ok(BoxDtos.BoxResponse.from(
                boxes.patchQuantity(currentPartnerId(), id, req.quantityAvailable())));
    }

    @Operation(summary = "Hide a box")
    @PostMapping("/{id}/hide")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<BoxDtos.BoxResponse> hide(@PathVariable UUID id) {
        return ResponseEntity.ok(BoxDtos.BoxResponse.from(boxes.hide(currentPartnerId(), id)));
    }

    @Operation(summary = "Вернуть скрытый бокс в продажу")
    @PostMapping("/{id}/show")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<BoxDtos.BoxResponse> show(@PathVariable UUID id) {
        return ResponseEntity.ok(BoxDtos.BoxResponse.from(boxes.show(currentPartnerId(), id)));
    }

    @Operation(summary = "Все боксы моего заведения: в продаже, скрытые, распроданные",
            description = "Публичный /by-partner отдаёт только то, что можно купить. Архивные — по includeArchived=true.")
    @GetMapping("/partner/me")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<List<BoxDtos.BoxResponse>> mine(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean includeArchived) {
        return ResponseEntity.ok(enricher.toResponses(
                boxes.listByPartner(currentPartnerId(), includeArchived), null, null));
    }

    @Operation(summary = "Delete a box (only if no active orders)")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER', 'PARTNER_STAFF')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        boxes.delete(currentPartnerId(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Public: get box details",
            description = """
                    lat и lng (необязательно) — точка покупателя: тогда в ответе distanceMeters
                    и distanceText («2,4 км»). location — точка выдачи для карты приложения:
                    partnerId + latitude/longitude (готовый mapDeepLink); mapLinks — внешние
                    карты, только для кнопки «Маршрут».
                    """)
    @GetMapping("/{id}")
    public ResponseEntity<BoxDtos.BoxResponse> get(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Double lat,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Double lng,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Double lon) {
        return ResponseEntity.ok(enricher.toResponse(boxes.publicById(id), lat, lng != null ? lng : lon));
    }

    @Operation(summary = "Public: list partner boxes",
            description = "Все боксы заведения, которые можно купить. Закрытое сейчас заведение боксы не прячет.")
    @GetMapping("/by-partner/{partnerId}")
    public ResponseEntity<List<BoxDtos.BoxResponse>> byPartner(
            @PathVariable UUID partnerId,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Double lat,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Double lng) {
        // Страница заведения: сначала самые большие скидки; при равной скидке — новые выше, как раньше.
        List<kz.foodsave.boxservice.domain.Box> byDiscount = boxes.listVisibleByPartner(partnerId).stream()
                .sorted(java.util.Comparator.comparing(
                        (kz.foodsave.boxservice.domain.Box b) -> b.effectiveDiscountPercent() == null
                                ? java.math.BigDecimal.ZERO : b.effectiveDiscountPercent()).reversed())
                .toList();
        return ResponseEntity.ok(enricher.toCustomerResponses(byDiscount, lat, lng));
    }

    @Operation(summary = "Share info: ссылка + текст + картинка для кнопки «Поделиться»",
            description = """
                    shareUrl открывается у всех: с приложением — в приложении, без него —
                    как страница бокса. Мессенджеры (WhatsApp, Telegram) показывают по ней
                    превью с фото, названием и ценой.

                    shareText — готовый текст для системного окна «Поделиться»
                    (Share.share(shareText) во Flutter).
                    """)
    @GetMapping("/{id}/share")
    public ResponseEntity<ShareInfo> share(@PathVariable UUID id) {
        var b = boxes.publicById(id);
        String price = b.getPrice().setScale(0, java.math.RoundingMode.HALF_UP).toPlainString();
        long discount = b.getDiscountPercent() == null ? 0 :
                b.getDiscountPercent().setScale(0, java.math.RoundingMode.HALF_UP).longValue();
        String partner = b.getPartnerNameDenorm() == null ? "" : " в «" + b.getPartnerNameDenorm() + "»";
        String title = b.getTitle() + " — " + price + " ₸" + (discount > 0 ? " (−" + discount + "%)" : "");
        String desc = "Спасённая еда" + partner + ". Заберите " + SharePage.pickupText(b)
                + " через приложение FoodSave.";
        String webUrl = enricher.shareUrl(id);
        String og = SharePage.ogImage(b);
        String text = title + partner + "\n" + webUrl;
        return ResponseEntity.ok(new ShareInfo(webUrl, "foodsave://box/" + id, title, desc, og, text));
    }

    public record ShareInfo(String shareUrl, String deepLink,
                            String ogTitle, String ogDescription, String ogImageUrl,
                            String shareText) {}

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId()
                .map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
