package com.college.files;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    public record FileView(UUID id, String name, String contentType, long sizeBytes, String sha256, UUID ownerId,
                           String audience, String linkedEntityType, UUID linkedEntityId, Instant createdAt) {
        static FileView of(StoredFile f) {
            return new FileView(f.getId(), f.getOriginalName(), f.getContentType(), f.getSizeBytes(), f.getSha256(),
                    f.getOwnerId(), f.getAudience(), f.getLinkedEntityType(), f.getLinkedEntityId(), f.getCreatedAt());
        }
    }

    private final FileService files;

    public FileController(FileService files) {
        this.files = files;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public FileView upload(@RequestPart("file") MultipartFile file,
                           @RequestParam(required = false) String entityType,
                           @RequestParam(required = false) UUID entityId,
                           @RequestParam(required = false) String audience) {
        return FileView.of(files.upload(file, entityType, entityId, audience, null));
    }

    @GetMapping
    public List<FileView> list(@RequestParam String entityType, @RequestParam UUID entityId) {
        return files.listFor(entityType, entityId).stream().map(FileView::of).toList();
    }

    @GetMapping("/{id}")
    public FileView metadata(@PathVariable UUID id) {
        return FileView.of(files.metadata(id));
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<Resource> content(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean inline) {
        StoredFile f = files.metadata(id);
        boolean safeInline = inline && (f.getContentType().startsWith("image/") || f.getContentType().equals("application/pdf"));
        ContentDisposition cd = (safeInline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(f.getOriginalName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.getContentType()))
                .contentLength(f.getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(new FileSystemResource(files.content(f)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        files.delete(id);
    }
}
