package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.application.BoxEnricher;
import kz.foodsave.boxservice.application.BoxService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Боксы глазами платформы.
 *
 * <p>Обычно бокс выставляет само заведение. Но команде FoodSave приходится
 * заводить боксы за партнёра: при подключении офлайн, при подмене сломанной
 * выкладки или когда акцию ставит сама платформа. Поэтому те же операции
 * доступны админу с явным указанием, чьё это заведение.</p>
 */
@RestController
@RequestMapping("/api/v1/admin/boxes")
@Tag(name = "Boxes (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminBoxController {

    private final BoxService boxes;
    private final BoxEnricher enricher;

    public AdminBoxController(BoxService boxes, BoxEnricher enricher) {
        this.boxes = boxes;
        this.enricher = enricher;
    }

    @Operation(summary = "Все боксы платформы или боксы одного заведения, включая скрытые и распроданные")
    @GetMapping
    public ResponseEntity<Page<BoxDtos.BoxResponse>> list(
            @RequestParam(required = false) UUID partnerId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, 100);
        var pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        if (partnerId != null) {
            var all = boxes.listByPartner(partnerId, true);
            int from = Math.min(safePage * safeSize, all.size());
            int to = Math.min(from + safeSize, all.size());
            var content = enricher.toResponses(all.subList(from, to), null, null);
            return ResponseEntity.ok(new org.springframework.data.domain.PageImpl<>(content, pageable, all.size()));
        }
        return ResponseEntity.ok(boxes.listForAdmin(q, pageable)
                .map(box -> enricher.toResponse(box, null, null)));
    }

    @Operation(summary = "Бокс по id, включая скрытые, распроданные и просроченные")
    @GetMapping("/{id}")
    public ResponseEntity<BoxDtos.BoxResponse> get(@PathVariable UUID id) {
        return ResponseEntity.ok(enricher.toResponse(boxes.byId(id), null, null));
    }

    @Operation(summary = "Создать бокс за заведение")
    @PostMapping
    public ResponseEntity<BoxDtos.BoxResponse> create(@RequestParam UUID partnerId,
                                                      @Valid @RequestBody BoxDtos.CreateBoxRequest req) {
        return ResponseEntity.ok(enricher.toResponse(boxes.create(partnerId, req), null, null));
    }

    @Operation(summary = "Изменить бокс")
    @PutMapping("/{id}")
    public ResponseEntity<BoxDtos.BoxResponse> update(@PathVariable UUID id,
                                                      @RequestParam UUID partnerId,
                                                      @Valid @RequestBody BoxDtos.UpdateBoxRequest req) {
        return ResponseEntity.ok(enricher.toResponse(boxes.update(partnerId, id, req), null, null));
    }

    @Operation(summary = "Скрыть или вернуть бокс в продажу")
    @PostMapping("/{id}/hidden")
    public ResponseEntity<BoxDtos.BoxResponse> hidden(@PathVariable UUID id,
                                                      @RequestParam UUID partnerId,
                                                      @RequestParam boolean hidden) {
        return ResponseEntity.ok(enricher.toResponse(
                hidden ? boxes.hide(partnerId, id) : boxes.show(partnerId, id), null, null));
    }

    @Operation(summary = "Удалить бокс")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, @RequestParam UUID partnerId) {
        boxes.delete(partnerId, id);
        return ResponseEntity.noContent().build();
    }
}
