package kz.foodsave.fileservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.fileservice.api.dto.FileDtos;
import kz.foodsave.fileservice.application.FileService;
import kz.foodsave.fileservice.domain.Bucket;
import kz.foodsave.fileservice.domain.FileMetadata;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/files")
@Tag(name = "Files")
public class FileController {

    private final FileService files;

    public FileController(FileService files) { this.files = files; }

    @Operation(summary = "Upload an image or UGC MP4 (multipart). Images are converted to WebP.")
    @PostMapping("/upload")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<FileDtos.FileResponse> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("bucket") String bucket) {
        FileMetadata m = files.upload(currentKeycloakId(), Bucket.fromValue(bucket), file);
        return ResponseEntity.ok(FileDtos.FileResponse.from(m, files.publicBaseUrl()));
    }

    @Operation(summary = "Get file metadata + URL")
    @GetMapping("/{id}")
    public ResponseEntity<FileDtos.FileResponse> get(@PathVariable UUID id) {
        FileMetadata m = files.get(id);
        return ResponseEntity.ok(FileDtos.FileResponse.from(m, files.publicBaseUrl()));
    }

    @Operation(summary = "Отдать сам файл. Публично: картинки боксов и заведений видны всем.")
    @GetMapping("/{bucket}/{objectKey}")
    public ResponseEntity<byte[]> content(@PathVariable String bucket, @PathVariable String objectKey) {
        FileService.ObjectContent object = files.download(bucket, objectKey);
        return ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.parseMediaType(object.contentType()))
                // Ключ содержит uuid и не переиспользуется, поэтому кэшируем надолго.
                .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; img-src 'self'")
                .header("Content-Disposition", "inline")
                .body(object.bytes());
    }

    @Operation(summary = "Delete a file (only the owner)")
    @DeleteMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        files.delete(id, currentKeycloakId());
        return ResponseEntity.noContent().build();
    }

    private static UUID currentKeycloakId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }
}
