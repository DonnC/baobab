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

    public BaobabFileController(BaobabFileService fileService, BaobabSecurityService security,
            BaobabRecordAccess access, BResourceRegistry registry, BaobabDB database,
            AuthorizedDocumentWriter writer) {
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
        BaobabStoredMediaResponse response = fileService.upload(
                new BaobabFileUploadCommand(documentType, recordId, attachmentDraftId, isPrivate, folderPath, storageProvider),
                file);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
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

    /**
     * A private file is readable by whoever may read the record it is attached to, within their
     * record scope; a draft not yet attached only by its uploader. Anything else answers 404, so a
     * guessed file id reveals nothing. Files are looked up in the caller's tenant only.
     */
    private void requireReadable(UUID fileId) {
        if (TenantContext.current().map(TenantExecution::systemMode).orElse(false)) {
            return;
        }
        BaobabFileService.FileAccess file = fileService.access(fileId);
        if (!file.privateFile()) {
            return; // Public files are served to anyone, here and at their shareable link.
        }
        if (file.attachedToType() == null) {
            String caller = TenantContext.current().map(TenantExecution::userId).orElse(null);
            if (caller == null || !caller.equalsIgnoreCase(file.owner())) {
                throw new BaobabNotFoundException("File", fileId.toString());
            }
            return;
        }
        String type = file.attachedToType();
        if (registry.find(type).isEmpty() || !access.canReach(type, BaobabRecordAccess.READ)) {
            throw new BaobabNotFoundException("File", fileId.toString());
        }
        BaobabDocument record = file.attachedToId() == null ? null
                : database.getDocumentById(registry.getRequired(type), UUID.fromString(file.attachedToId())).orElse(null);
        // A file whose record is gone stays with those who read every record of its type.
        boolean readable = record != null ? access.within(type, BaobabRecordAccess.READ, record)
                : security.hasDocumentPermission(type, BaobabRecordAccess.READ) && access.conditions(type, BaobabRecordAccess.READ).isEmpty();
        if (!readable) {
            throw new BaobabNotFoundException("File", fileId.toString());
        }
    }

    private ResponseEntity<Resource> render(UUID fileId, boolean download) {
        AuditExecutionContext.target(BaobabConstants.Resources.FILE,fileId.toString(),fileId.toString());
        AuditExecutionContext.action(download?AuditFields.FILE_DOWNLOAD:AuditFields.FILE_CONTENT,AuditCategory.REQUEST);
        Resource resource = fileService.loadContent(fileId);
        MediaType mediaType = fileService.resolveMediaType(fileId);
        String fileName = fileService.resolveDownloadFileName(fileId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        if (download) {
            headers.setContentDisposition(ContentDisposition.attachment().filename(fileName).build());
        } else {
            headers.setContentDisposition(ContentDisposition.inline().filename(fileName).build());
        }
        return new ResponseEntity<>(resource, headers, HttpStatus.OK);
    }
}
