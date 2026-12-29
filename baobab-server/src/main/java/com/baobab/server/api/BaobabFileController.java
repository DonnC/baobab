package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.audit.*;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.server.files.BaobabFileService;
import com.baobab.server.files.BaobabFileUploadCommand;
import com.baobab.server.files.BaobabStoredMediaResponse;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Set;
import java.util.UUID;

@RestController
public class BaobabFileController {

    private final BaobabFileService fileService;
    private final BaobabSecurityService security;
    private final BaobabRecordAccess access;
    private final BResourceRegistry registry;
    private final BaobabDB database;
    private final AuthorizedDocumentWriter writer;
    private final com.baobab.server.files.FileReadAccess readAccess;

    public BaobabFileController(BaobabFileService fileService, BaobabSecurityService security,
            BaobabRecordAccess access, BResourceRegistry registry, BaobabDB database,
            AuthorizedDocumentWriter writer, com.baobab.server.files.FileReadAccess readAccess) {
        this.readAccess = readAccess;
        this.fileService = fileService;
        this.security = security;
        this.access = access;
        this.registry = registry;
        this.database = database;
        this.writer = writer;
    }

    @PostMapping("/api/core/files/upload")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<BaobabStoredMediaResponse> upload(
            @RequestParam(BaobabConstants.FileStorage.FORM_FIELD_FILE) MultipartFile file,
            @RequestParam(BaobabConstants.FileStorage.FORM_FIELD_DOCUMENT_TYPE) String documentType,
            @RequestParam(value = BaobabConstants.FileStorage.FORM_FIELD_DOCUMENT_ID, required = false) String documentId,
            @RequestParam(value = BaobabConstants.FileStorage.FORM_FIELD_ATTACHMENT_DRAFT_ID, required = false) String attachmentDraftId,
            @RequestParam(value = BaobabConstants.FileStorage.FORM_FIELD_IS_PRIVATE, defaultValue = "true") boolean isPrivate,
            @RequestParam(value = BaobabConstants.FileStorage.FORM_FIELD_FOLDER_PATH, required = false) String folderPath,
            @RequestParam(value = BaobabConstants.FileStorage.FORM_FIELD_STORAGE_PROVIDER, required = false) String storageProvider) {
        String recordId = requireAttachable(documentType, documentId, attachmentDraftId);
        // A public file is served to anyone on this site's address, so publishing is its own right.
        if (!isPrivate && !security.hasDocumentPermission(BaobabConstants.Resources.FILE, com.baobab.core.service.FileService.PUBLISH))
            throw new BaobabPermissionDeniedException("Not permitted to publish files. Upload it as private, or ask for the File publish right.");
        BaobabStoredMediaResponse response = fileService.upload(
                new BaobabFileUploadCommand(documentType, recordId, attachmentDraftId, isPrivate, folderPath, storageProvider),
                file);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** Files one batched read may ask for. */
    static final int MOST_METADATA = 100;

    /**
     * The details of several files in one read, such as every attachment of a form: {@code files} holds those the
     * user may read, {@code missing} the rest (gone, or not theirs: the answer does not say which). At most 100 ids.
     */
    @GetMapping("/api/core/files/metadata")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<java.util.Map<String, Object>> metadataOf(@org.springframework.web.bind.annotation.RequestParam String ids) {
        java.util.LinkedHashSet<UUID> wanted = new java.util.LinkedHashSet<>();
        for (String id : ids.split(",")) {
            if (id.isBlank()) continue;
            try {
                wanted.add(UUID.fromString(id.trim()));
            } catch (IllegalArgumentException notAnId) {
                throw new com.baobab.core.exception.BaobabValidationException("ids: " + id.trim() + " is not a file id.");
            }
        }
        if (wanted.size() > MOST_METADATA)
            throw new com.baobab.core.exception.BaobabValidationException("ids: at most " + MOST_METADATA + " files in one read, and this asks for "
                    + wanted.size() + ". Ask in parts.");
        java.util.Set<UUID> readable = readAccess.readable(wanted);
        java.util.Map<String, Object> found = new java.util.LinkedHashMap<>();
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (UUID id : wanted) {
            if (readable.contains(id)) found.put(id.toString(), fileService.getMedia(id));
            else missing.add(id.toString());
        }
        AuditExecutionContext.action(AuditFields.FILE_METADATA, AuditCategory.REQUEST);
        return ResponseEntity.ok(java.util.Map.of("files", found, "missing", missing));
    }

    /**
     * One folder for a file browser: the folders directly in it and a page of its files the user may read, newest
     * first or by name ({@code sort=name}). {@code path} is empty for the top; {@code size} is up to 200.
     */
    @GetMapping("/api/core/files/folder")
    @PreAuthorize("hasPermission('File', 'READ_RECORDS')")
    public ResponseEntity<com.baobab.core.files.BaobabFiles.Folder> folder(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String path,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String search,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String sort,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "1") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(fileService.folder(path,
                new com.baobab.core.files.BaobabFiles.Browse(search, "name".equalsIgnoreCase(sort), page, size)));
    }

    @GetMapping("/api/core/files/{fileId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<BaobabStoredMediaResponse> metadata(@PathVariable UUID fileId) {
        requireReadable(fileId);
        AuditExecutionContext.target(BaobabConstants.Resources.FILE,fileId.toString(),fileId.toString());
        AuditExecutionContext.action(AuditFields.FILE_METADATA,AuditCategory.REQUEST);
        return ResponseEntity.ok(fileService.getMedia(fileId));
    }

    @GetMapping("/api/core/files/{fileId}/content")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Resource> content(@PathVariable UUID fileId) {
        requireReadable(fileId);
        return render(fileId, false);
    }

    @GetMapping("/api/core/files/{fileId}/download")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Resource> download(@PathVariable UUID fileId) {
        requireReadable(fileId);
        return render(fileId, true);
    }

    @GetMapping("/files/public/{tenantId}/{fileId}/{fileName}")
    public ResponseEntity<Resource> publicContent(
            @PathVariable String tenantId,
            @PathVariable UUID fileId,
            @PathVariable String fileName) {
        return TenantContext.callAs(
                new TenantExecution(tenantId, BaobabConstants.DEFAULT_ACTOR, Set.of(), false),
                () -> {
                    fileService.requirePublicFile(fileId);
                    return render(fileId, false);
                });
    }

    /**
     * Attaching to a saved record changes it, so the caller must be able to edit that record, by role or through an
     * Edit share, or have created it themselves. A draft belongs to a record still to be saved, so it needs only the type's rights.
     *
     * @return the saved record's id, however the caller named it, or null for a draft
     */
    private String requireAttachable(String type, String documentId, String draftId) {
        boolean write = security.hasDocumentPermission(type, "WRITE");
        boolean create = security.hasDocumentPermission(type, "CREATE");
        if (!write && !create && !access.canReach(type, BaobabRecordAccess.WRITE)) {
            throw new BaobabPermissionDeniedException("Not permitted to attach files to " + type);
        }
        boolean saved = documentId != null && !documentId.isBlank();
        // A saved record's id sent as a draft id would reach that record too.
        String target = saved ? documentId.trim() : draftId != null && isRecord(type, draftId.trim()) ? draftId.trim() : null;
        if (target == null) {
            if (!write && !create) {
                throw new BaobabPermissionDeniedException("Not permitted to attach files to a new " + type);
            }
            return null;
        }
        BaobabDocument record = writer.find(type, target).orElseThrow(() -> new BaobabNotFoundException(type, target));
        String caller = TenantContext.current().map(TenantExecution::userId).orElse(null);
        boolean ownRecord = create && caller != null && caller.equalsIgnoreCase(record.getOwner())
                && access.within(type, BaobabRecordAccess.DIRECT, record);
        if (!ownRecord && !access.allows(type, BaobabRecordAccess.WRITE, record)) {
            throw new BaobabPermissionDeniedException("Not permitted to attach files to this " + type);
        }
        return record.getId().toString();
    }

    private boolean isRecord(String type, String id) {
        return registry.find(type).isPresent() && BaobabUuidUtils.parseUuid(id)
                .flatMap(uuid -> database.getDocumentById(registry.getRequired(type), uuid)).isPresent();
    }

    /** A file the caller may not read answers 404, so a guessed file id reveals nothing. */
    private void requireReadable(UUID fileId) {
        if (!readAccess.readable(fileId)) throw new BaobabNotFoundException("File", fileId.toString());
    }

    private static final String FILE_POLICY = "default-src 'none'; img-src 'self' data:; media-src 'self'; style-src 'unsafe-inline'; frame-ancestors 'self'";
    private static final java.util.Set<String> IN_PAGE = java.util.Set.of("image/png", "image/jpeg", "image/gif", "image/webp",
            "image/bmp", "image/avif", "image/x-icon", "image/vnd.microsoft.icon", "application/pdf", "text/plain", "text/csv");

    /** Types shown in the browser; anything a browser could run as a page or script is downloaded instead. */
    static boolean opensInPage(MediaType type) {
        if (type == null) return false;
        String base = type.getType() + "/" + type.getSubtype();
        return IN_PAGE.contains(base.toLowerCase(java.util.Locale.ROOT))
                || "audio".equalsIgnoreCase(type.getType()) || "video".equalsIgnoreCase(type.getType());
    }

    private ResponseEntity<Resource> render(UUID fileId, boolean download) {
        AuditExecutionContext.target(BaobabConstants.Resources.FILE,fileId.toString(),fileId.toString());
        AuditExecutionContext.action(download?AuditFields.FILE_DOWNLOAD:AuditFields.FILE_CONTENT,AuditCategory.REQUEST);
        Resource resource = fileService.loadContent(fileId);
        MediaType mediaType = fileService.resolveMediaType(fileId);
        String fileName = fileService.resolveDownloadFileName(fileId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        // Uploaded content never runs on Baobab's address: only types a browser cannot execute open in the page,
        // everything else (HTML, SVG, XML, scripts, unknown) is downloaded, and no file response may run scripts.
        boolean pdf = MediaType.APPLICATION_PDF.isCompatibleWith(mediaType);
        if (!download && !opensInPage(mediaType)) download = true;
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", pdf ? FILE_POLICY : FILE_POLICY + "; sandbox");
        if (download) {
            headers.setContentDisposition(ContentDisposition.attachment().filename(fileName).build());
        } else {
            headers.setContentDisposition(ContentDisposition.inline().filename(fileName).build());
        }
        return new ResponseEntity<>(resource, headers, HttpStatus.OK);
    }
}
