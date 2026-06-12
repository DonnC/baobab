package com.baobab.server.api;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Set;
import java.util.UUID;

@RestController
public class BaobabFileController {

    private final BaobabFileService fileService;

    public BaobabFileController(BaobabFileService fileService) {
        this.fileService = fileService;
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
        BaobabStoredMediaResponse response = fileService.upload(
                new BaobabFileUploadCommand(documentType, documentId, attachmentDraftId, isPrivate, folderPath, storageProvider),
                file);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/api/core/files/{fileId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<BaobabStoredMediaResponse> metadata(@PathVariable UUID fileId) {
        return ResponseEntity.ok(fileService.getMedia(fileId));
    }

    @GetMapping("/api/core/files/{fileId}/content")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Resource> content(@PathVariable UUID fileId) {
        return render(fileId, false);
    }

    @GetMapping("/api/core/files/{fileId}/download")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Resource> download(@PathVariable UUID fileId) {
        return render(fileId, true);
    }

    @GetMapping("/files/public/{tenantId}/{fileId}/{fileName}")
    public ResponseEntity<Resource> publicContent(
            @PathVariable String tenantId,
            @PathVariable UUID fileId,
            @PathVariable String fileName) {
        TenantExecution existing = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(tenantId, BaobabConstants.DEFAULT_ACTOR, Set.of(), false));
        try {
            fileService.requirePublicFile(fileId);
            return render(fileId, false);
        } finally {
            if (existing == null) {
                TenantContext.clear();
            } else {
                TenantContext.setCurrent(existing);
            }
        }
    }

    private ResponseEntity<Resource> render(UUID fileId, boolean download) {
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
