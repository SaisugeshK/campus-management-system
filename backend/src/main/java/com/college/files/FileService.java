package com.college.files;

import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Private file storage outside the JAR and public static directory. Validates extension, size and leading bytes,
 * stores under an opaque key, and authorizes every read through the owning module's {@link FileAccessPolicy}.
 */
@Service
public class FileService {

    private static final Map<String, String> MIME = Map.of(
            "pdf", "application/pdf", "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "csv", "text/csv", "txt", "text/plain");

    private final StoredFileRepository files;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final AppProperties props;
    private final Map<String, FileAccessPolicy> policies;
    private final Path root;

    public FileService(StoredFileRepository files, CurrentUser currentUser, AuditService audit, AppProperties props,
                       List<FileAccessPolicy> policies) throws IOException {
        this.files = files;
        this.currentUser = currentUser;
        this.audit = audit;
        this.props = props;
        this.policies = policies.stream().collect(Collectors.toMap(FileAccessPolicy::entityType, Function.identity()));
        this.root = Path.of(props.storage().root()).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    @Transactional
    public StoredFile upload(MultipartFile upload, String entityType, UUID entityId, String audience, String retention) {
        AuthContext ctx = currentUser.get();
        if (upload == null || upload.isEmpty()) throw ApiException.badRequest("empty_file", "File is empty");
        if (upload.getSize() > props.storage().maxFileBytes()) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "File exceeds the size limit");
        }
        String name = sanitizeName(upload.getOriginalFilename());
        String ext = extension(name);
        if (!props.storage().allowedExtensions().contains(ext)) {
            throw ApiException.badRequest("file_type_not_allowed", "Allowed types: " + String.join(", ", props.storage().allowedExtensions()));
        }
        String aud = audience == null ? StoredFile.LINKED : audience.toUpperCase(Locale.ROOT);
        if (!Set.of(StoredFile.PRIVATE, StoredFile.LINKED, StoredFile.AUTHENTICATED).contains(aud)) {
            throw ApiException.badRequest("invalid_audience", "Public files are published through content workflows only");
        }
        if (entityType != null) {
            if (entityId == null) throw ApiException.badRequest("entity_required", "Entity id required");
            FileAccessPolicy policy = policies.get(entityType);
            if (policy == null || !policy.canAttach(ctx, entityId)) {
                throw ApiException.forbidden("You cannot attach files to this record");
            }
        } else if (StoredFile.LINKED.equals(aud)) {
            aud = StoredFile.PRIVATE;
        }
        UUID id = UUID.randomUUID();
        LocalDate today = LocalDate.now();
        String key = today.getYear() + "/" + String.format("%02d", today.getMonthValue()) + "/" + id + ".bin";
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) throw new IllegalStateException("Invalid storage path");
        String sha;
        try {
            Files.createDirectories(target.getParent());
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(upload.getInputStream(), md)) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            sha = HexFormat.of().formatHex(md.digest());
            verifySignature(target, ext);
        } catch (ApiException e) {
            deleteQuietly(target);
            throw e;
        } catch (Exception e) {
            deleteQuietly(target);
            throw new IllegalStateException("Could not store file", e);
        }
        StoredFile f = new StoredFile();
        f.setId(id);
        f.setOriginalName(name);
        f.setContentType(MIME.get(ext));
        f.setSizeBytes(upload.getSize());
        f.setSha256(sha);
        f.setStorageKey(key);
        f.setOwnerId(ctx.userId());
        f.setAudience(aud);
        f.setLinkedEntityType(entityType);
        f.setLinkedEntityId(entityId);
        f.setRetentionCategory(retention == null ? "GENERAL" : retention);
        f.setCreatedAt(Instant.now());
        files.save(f);
        audit.record("file.upload", "StoredFile", id, name, entityType == null ? Map.of() : Map.of("linkedTo", entityType + ":" + entityId));
        return f;
    }

    /**
     * Stores a file the server generated (for example a report export) as a private file owned by {@code ownerId}.
     * No attach policy applies: the caller has already checked the owner may have this content.
     */
    @Transactional
    public StoredFile storeGenerated(byte[] content, String name, String contentType, UUID ownerId, String retention) {
        UUID id = UUID.randomUUID();
        LocalDate today = LocalDate.now();
        String key = today.getYear() + "/" + String.format("%02d", today.getMonthValue()) + "/" + id + ".bin";
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) throw new IllegalStateException("Invalid storage path");
        String sha;
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
            sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception e) {
            deleteQuietly(target);
            throw new IllegalStateException("Could not store file", e);
        }
        StoredFile f = new StoredFile();
        f.setId(id);
        f.setOriginalName(sanitizeName(name));
        f.setContentType(contentType);
        f.setSizeBytes(content.length);
        f.setSha256(sha);
        f.setStorageKey(key);
        f.setOwnerId(ownerId);
        f.setAudience(StoredFile.PRIVATE);
        f.setRetentionCategory(retention == null ? "GENERAL" : retention);
        f.setCreatedAt(Instant.now());
        files.saveAndFlush(f); // callers link to it with plain SQL in the same transaction
        audit.recordAs(ownerId, "file.generate", "StoredFile", id, f.getOriginalName());
        return f;
    }

    @Transactional(readOnly = true)
    public StoredFile metadata(UUID id) {
        StoredFile f = files.findById(id).filter(x -> x.getDeletedAt() == null).orElseThrow(() -> ApiException.notFound("File"));
        if (!StoredFile.PUBLIC.equals(f.getAudience())) {
            if (!canRead(currentUser.get(), f)) throw ApiException.notFound("File");
        }
        return f;
    }

    @Transactional(readOnly = true)
    public Path content(StoredFile f) {
        Path p = root.resolve(f.getStorageKey()).normalize();
        if (!p.startsWith(root) || !Files.exists(p)) throw ApiException.notFound("File");
        return p;
    }

    @Transactional(readOnly = true)
    public List<StoredFile> listFor(String entityType, UUID entityId) {
        AuthContext ctx = currentUser.get();
        FileAccessPolicy policy = policies.get(entityType);
        if (policy == null || !policy.canRead(ctx, entityId)) throw ApiException.forbidden("You cannot view files of this record");
        return files.findByLinkedEntityTypeAndLinkedEntityIdAndDeletedAtIsNullOrderByCreatedAtAsc(entityType, entityId);
    }

    @Transactional
    public void delete(UUID id) {
        AuthContext ctx = currentUser.get();
        StoredFile f = files.findById(id).filter(x -> x.getDeletedAt() == null).orElseThrow(() -> ApiException.notFound("File"));
        boolean canEdit = f.getOwnerId().equals(ctx.userId()) && (f.getLinkedEntityType() == null
                || Optional.ofNullable(policies.get(f.getLinkedEntityType())).map(p -> p.canAttach(ctx, f.getLinkedEntityId())).orElse(false));
        if (!canEdit) throw ApiException.forbidden("You cannot remove this file");
        f.setDeletedAt(Instant.now());
        files.save(f);
        audit.record("file.delete", "StoredFile", id, f.getOriginalName());
    }

    /** Reassigns a file to a record (e.g. upload first, then submit the form that creates the record). */
    @Transactional
    public void link(UUID fileId, String entityType, UUID entityId) {
        AuthContext ctx = currentUser.get();
        StoredFile f = files.findById(fileId).filter(x -> x.getDeletedAt() == null).orElseThrow(() -> ApiException.notFound("File"));
        if (!f.getOwnerId().equals(ctx.userId())) throw ApiException.forbidden("Not your file");
        f.setLinkedEntityType(entityType);
        f.setLinkedEntityId(entityId);
        f.setAudience(StoredFile.LINKED);
        files.save(f);
    }

    public boolean canRead(AuthContext ctx, StoredFile f) {
        if (f.getOwnerId().equals(ctx.userId())) return true;
        if (StoredFile.AUTHENTICATED.equals(f.getAudience()) || StoredFile.PUBLIC.equals(f.getAudience())) return true;
        if (StoredFile.LINKED.equals(f.getAudience()) && f.getLinkedEntityType() != null) {
            FileAccessPolicy p = policies.get(f.getLinkedEntityType());
            return p != null && p.canRead(ctx, f.getLinkedEntityId());
        }
        return false;
    }

    static String sanitizeName(String original) {
        String n = original == null ? "file" : original.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (n.isEmpty() || n.startsWith(".")) n = "file" + n;
        return n.length() > 200 ? n.substring(n.length() - 200) : n;
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** Rejects files whose leading bytes do not match the declared extension (simple content-type sniffing). */
    static void verifySignature(Path file, String ext) throws IOException {
        byte[] head = new byte[8];
        int n;
        try (InputStream in = Files.newInputStream(file)) {
            n = in.readNBytes(head, 0, head.length);
        }
        boolean ok = switch (ext) {
            case "pdf" -> n >= 4 && head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F';
            case "png" -> n >= 4 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G';
            case "jpg", "jpeg" -> n >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF;
            case "docx", "xlsx" -> n >= 2 && head[0] == 'P' && head[1] == 'K';
            case "csv", "txt" -> isText(file);
            default -> false;
        };
        if (!ok) throw ApiException.badRequest("content_mismatch", "File content does not match its type");
    }

    private static boolean isText(Path file) throws IOException {
        byte[] sample;
        try (InputStream in = Files.newInputStream(file)) {
            sample = in.readNBytes(4096);
        }
        for (byte b : sample) if (b == 0) return false;
        return true;
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // best effort cleanup
        }
    }
}
