package kz.foodsave.reviewservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import kz.foodsave.reviewservice.application.FoodSaveFindVideoService;
import kz.foodsave.reviewservice.domain.FindVideoStatus;
import kz.foodsave.reviewservice.domain.FoodSaveFindVideo;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/find-videos")
@Tag(name = "FoodSave Finds")
public class FoodSaveFindVideoController {
    private final FoodSaveFindVideoService finds;
    public FoodSaveFindVideoController(FoodSaveFindVideoService finds) { this.finds = finds; }

    public record SubmitRequest(@NotNull UUID orderId, UUID videoFileId,
                                @Size(max = 2048) String externalUrl,
                                @Size(max = 500) String caption) {}
    public record ModerateRequest(@NotNull FindVideoStatus status, @Size(max = 500) String note) {}
    public record Response(UUID id, UUID orderId, UUID partnerId, UUID videoFileId, String externalUrl, String caption,
                           FindVideoStatus status, long votes, Instant createdAt, Instant publishedAt) {
        static Response from(FoodSaveFindVideo v, long votes) {
            return new Response(v.getId(), v.getOrderId(), v.getPartnerId(), v.getVideoFileId(), v.getExternalUrl(), v.getCaption(),
                    v.getStatus(), votes, v.getCreatedAt(), v.getPublishedAt());
        }
    }

    @Operation(summary = "Submit a completed-pickup FoodSave Find for moderation")
    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public Response submit(@Valid @RequestBody SubmitRequest request) {
        FoodSaveFindVideo video = finds.submit(currentUser(), request.orderId(), request.videoFileId(),
                request.externalUrl(), request.caption());
        return Response.from(video, 0);
    }

    @Operation(summary = "Published FoodSave Find feed")
    @GetMapping
    public Page<Response> feed(Pageable pageable) { return finds.feed(pageable).map(v -> Response.from(v, finds.votesFor(v.getId()))); }

    @Operation(summary = "FoodSave Find weekly leaderboard")
    @GetMapping("/weekly")
    public Page<Response> weekly(Pageable pageable) { return finds.weeklyLeaders(pageable).map(v -> Response.from(v, finds.votesFor(v.getId()))); }

    @GetMapping("/mine") @PreAuthorize("hasRole('CUSTOMER')")
    public Page<Response> mine(Pageable pageable) { return finds.mine(currentUser(), pageable).map(v -> Response.from(v, finds.votesFor(v.getId()))); }

    @PostMapping("/{id}/vote") @PreAuthorize("hasRole('CUSTOMER')")
    public java.util.Map<String, Long> vote(@PathVariable UUID id) { return java.util.Map.of("votes", finds.vote(currentUser(), id)); }

    @GetMapping("/admin/pending") @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public Page<Response> pending(Pageable pageable) { return finds.pending(pageable).map(v -> Response.from(v, finds.votesFor(v.getId()))); }

    @PutMapping("/admin/{id}/moderate") @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public Response moderate(@PathVariable UUID id, @Valid @RequestBody ModerateRequest request) {
        FoodSaveFindVideo video = finds.moderate(id, request.status(), request.note(), currentUser());
        return Response.from(video, finds.votesFor(id));
    }

    private static UUID currentUser() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }
}
