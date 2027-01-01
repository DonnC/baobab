package com.baobab.server.files;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.files.BaobabFileStorageProvider;
import com.baobab.core.Baobab;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.service.FileService;
import com.baobab.core.settings.BaobabSettings;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.config.BaobabFileStorageProperties;
import java.io.File;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.cache.Cache;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class BaobabFileService implements BaobabFiles {

    private static final Pattern FILE_LINK = Pattern.compile(
            "(?:/api/core/files|" + Pattern.quote(BaobabConstants.FileStorage.PUBLIC_ROUTE_PREFIX) + "/[^/]+)/([0-9a-fA-F-]{36})(?:[/?]|$)");

    private final BaobabDB baobabDB;
    private final BResourceRegistry resourceRegistry;
    private final Cache fileCache;
    private final BaobabFileStorageProviderRegistry storageProviderRegistry;
    private final BaobabFileStorageProperties properties;

    private BaobabSecurityService securityService;
    private DocumentService<BaobabDocument> documents;
    private final FileFolders folders = new FileFolders();

    @Override
    public Folder folder(String path, Browse browse) {
        return folders.folder(path, browse == null ? Browse.first() : browse);
    }

    @Autowired
    void setDocuments(@Lazy DocumentService<BaobabDocument> documents) {
        this.documents = documents;
    }

    @Autowired
    void setSecurityService(@Lazy BaobabSecurityService securityService) {
        this.securityService = securityService;
    }

    private FileReadAccess readAccess;

    /** The read check Desk uses, for {@link #open(String)}; lazy because it reads files through this service. */
    @Autowired
    void setReadAccess(@Lazy FileReadAccess readAccess) {
        this.readAccess = readAccess;
    }

    public BaobabFileService(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry,
            BaobabCaches caches,
            BaobabFileStorageProviderRegistry storageProviderRegistry,
            BaobabFileStorageProperties properties) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.fileCache = caches.workspace(BaobabConstants.CacheRegions.FILES);
        this.storageProviderRegistry = storageProviderRegistry;
        this.properties = properties;
    }

    /**
     * The file an attachment value refers to: a media object ({@code fileId} or {@code url}), that object as JSON
     * text, a private or public file link, or a bare file id.
     */
    public static Optional<UUID> fileIdOf(Object value) {
        if (value instanceof Map<?, ?> media) {
            Object reference = media.get("fileId") != null ? media.get("fileId") : media.get("url");
            return reference == null ? Optional.empty() : fileIdOf(reference.toString());
        }
        if (!(value instanceof String text) || text.isBlank()) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        if (trimmed.startsWith("{")) {
            try {
                return fileIdOf(BaobabJsonUtils.toMap(trimmed));
            } catch (RuntimeException notJson) {
                return Optional.empty();
            }
        }
        Matcher link = FILE_LINK.matcher(trimmed);
        String candidate = link.find() ? link.group(1) : trimmed;
        try {
            return Optional.of(UUID.fromString(candidate));
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }

    /** Files one person may keep on forms not yet saved; the nightly clean-up removes them after a day. */
    @Value("${baobab.files.max-unsaved-uploads:100}")
    private int maxUnsavedUploads = 100;

    /** What System Settings allow people to upload; absent in tests that build the service by hand. */
    @Autowired(required = false)
    private BaobabSettingsProvider settings;

    /**
     * The workspace's upload rules for a file a person sends: its size and type, refused with a clear message.
     * Files the server makes itself, such as report exports, are not people's uploads and skip this.
     */
    private BaobabSettings.Files checkUpload(String fileName, long size) {
        if (settings == null) return null;
        var rules = settings.current().files();
        if (rules.blocked(fileName))
            throw new BaobabValidationException("Files of this type can't be uploaded here: " + fileName + ". Ask a System Manager if you need to.");
        if (size > rules.maxUploadBytes())
            throw new BaobabValidationException("This file is larger than the " + Math.max(1, rules.maxUploadBytes() / (1024 * 1024)) + " MB allowed.");
        return rules;
    }

    private static boolean photo(String contentType, String fileName) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        return type.equals("image/jpeg") || type.equals("image/png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png");
    }

    public BaobabStoredMediaResponse upload(BaobabFileUploadCommand command, MultipartFile multipartFile) {
        validateUploadCommand(command, multipartFile);
        var rules = checkUpload(multipartFile.getOriginalFilename(), multipartFile.getSize());
        if (command.attachmentDraftId() != null && !command.attachmentDraftId().isBlank()) {
            int waiting = baobabDB.getList(fileDefinition(), List.of(
                    new FilterCriterion(BaobabConstants.FileFields.ATTACHMENT_DRAFT_ID, SqlFilterOperator.NE, null),
                    new FilterCriterion(BaobabConstants.FIELD_OWNER, SqlFilterOperator.EQ, currentActor())), maxUnsavedUploads + 1, 0).size();
            if (waiting >= maxUnsavedUploads)
                throw new BaobabValidationException("You have " + maxUnsavedUploads + " files on forms that are not saved yet. Save or close those forms first.");
        }
        String contentType = multipartFile.getContentType() == null || multipartFile.getContentType().isBlank()
                ? MediaType.APPLICATION_OCTET_STREAM_VALUE
                : multipartFile.getContentType();
        return storeFile(
                command.documentType(),
                command.documentId(),
                command.attachmentDraftId(),
                command.privateFile(),
                command.folderPath(),
                command.storageProvider(),
                multipartFile.getOriginalFilename(),
                multipartFile.getOriginalFilename(),
                contentType,
                withoutLocation(rules, multipartFile, contentType));
    }

    /** The upload as stored: a photo's location removed when System Settings ask, otherwise the file as sent. */
    private MultipartFile withoutLocation(BaobabSettings.Files rules, MultipartFile file, String contentType) {
        if (rules == null || !rules.removeImageLocation() || !photo(contentType, file.getOriginalFilename()))
            return new MultipartFileContentSource(file);
        try {
            return new ByteArrayContentSource(ImageLocation.remove(file.getBytes()), file.getOriginalFilename(), contentType);
        } catch (IOException unreadable) {
            throw new BaobabValidationException("The file could not be read. Try uploading it again.");
        }
    }

    /** Private source artifact owned only by its uploader; not a business-record attachment. */
    public BaobabStoredMediaResponse uploadPrivateSource(MultipartFile file) {
        BaobabStoredMediaResponse stored = upload(
                new BaobabFileUploadCommand(BaobabConstants.Resources.FILE, null, null, true, null, null), file);
        BaobabFileDescriptor descriptor = requireDescriptor(UUID.fromString(stored.fileId()));
        GenericDocument document = descriptor.document();
        document.getData().put(BaobabConstants.FileFields.ATTACHED_TO_TYPE, null);
        document.getData().put(BaobabConstants.FileFields.ATTACHED_TO_ID, null);
        baobabDB.save(fileDefinition(), document);
        cacheDescriptor(descriptor);
        return toStoredMedia(descriptor);
    }

    /**
     * A file the server made, such as a report export, stored privately for the current user only and attached to no
     * record. The content is read from {@code content} as it is stored, never held in memory whole.
     */
    public BaobabStoredMediaResponse storeGeneratedPrivate(String fileName, String contentType, Path content) {
        return storeGeneratedPrivate(fileName, contentType, content, null);
    }

    @Override
    public Stored store(String fileName, Path content, Options options) {
        Options given = options == null ? Options.none() : options;
        if (fileName == null || fileName.isBlank()) throw new BaobabValidationException("A stored file needs a name, such as statement.pdf.");
        if (content == null || !Files.isRegularFile(content)) throw new BaobabValidationException("There is no file to store at " + content + ".");
        String type = given.contentType() != null && !given.contentType().isBlank() ? given.contentType()
                : Optional.ofNullable(URLConnection.guessContentTypeFromName(fileName)).orElse(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        boolean system = TenantContext.requireCurrent().systemMode();
        // As for uploads: a public file needs File's publish right.
        if (!given.privateFile() && !system && !securityService.hasDocumentPermission(BaobabConstants.Resources.FILE, FileService.PUBLISH))
            throw new BaobabPermissionDeniedException("Not permitted to publish files. Store it as private, or ask for the File publish right.");
        String documentType = BaobabConstants.Resources.FILE;
        String documentId = null;
        if (given.attachToType() != null && !given.attachToType().isBlank()) {
            // Attaching needs what an upload to that record needs: the record is readable and the caller may change it.
            BaobabDocument record = Baobab.get(given.attachToType(), given.attachToName())
                    .orElseThrow(() -> new BaobabValidationException("There is no " + given.attachToType() + " " + given.attachToName() + " to attach the file to."));
            if (!system && !Baobab.can(record, BaobabRecordAccess.WRITE))
                throw new BaobabPermissionDeniedException("Attaching a file to " + given.attachToType() + " " + given.attachToName() + " needs the right to change it.");
            documentType = given.attachToType();
            documentId = record.getId() == null ? record.getName() : record.getId().toString();
        }
        if (given.replace() && documentId == null) throw new BaobabValidationException("Replacing a file needs the record it is attached to.");
        BaobabStoredMediaResponse stored = storeFile(documentType, documentId, null, given.privateFile(), given.folder(), null,
                fileName, fileName, type, new PathContentSource(content, fileName, type));
        if (given.replace()) replaceOlder(documentType, documentId, given.folder(), fileName, stored.fileId());
        return new Stored(stored.fileId(), stored.name(), given.folder(), stored.size() == null ? 0 : stored.size(), type,
                stored.downloadUrl() == null ? stored.url() : stored.downloadUrl());
    }

    /**
     * Deletes the files named {@code fileName} attached to the record in the folder, other than {@code keep}. The
     * caller was already allowed to attach to the record; deleting what it replaces runs as the server, so the content
     * goes with each record when the delete commits. It reads them a page at a time until none are left.
     */
    private static final int REPLACE_PAGE = 100;

    private void replaceOlder(String documentType, String documentId, String folder, String fileName, String keep) {
        String place = BaobabFiles.folderPath(folder);
        List<FilterCriterion> filters = new ArrayList<>(List.of(
                new FilterCriterion(BaobabConstants.FileFields.FILE_NAME, SqlFilterOperator.EQ, fileName),
                new FilterCriterion(BaobabConstants.FileFields.ATTACHED_TO_TYPE, SqlFilterOperator.EQ, documentType),
                new FilterCriterion(BaobabConstants.FileFields.ATTACHED_TO_ID, SqlFilterOperator.EQ, documentId)));
        Baobab.asSystem(() -> {
            // A page at a time until none are left: deleted copies leave the list, the ones kept move the page on.
            int kept = 0;
            while (true) {
                List<? extends BaobabDocument> page = documents.getList(BaobabConstants.Resources.FILE, filters, REPLACE_PAGE, kept);
                for (BaobabDocument old : page) {
                    Object at = old.fieldValue(BaobabConstants.FileFields.FOLDER_PATH);
                    if (old.getId() == null || old.getId().toString().equals(keep)
                            || !BaobabFiles.folderPath(at == null ? null : at.toString()).equals(place)) {
                        kept++;
                    } else {
                        documents.delete(old);
                    }
                }
                if (page.size() < REPLACE_PAGE) return null;
            }
        });
    }

    @Override
    public Stored store(String fileName, InputStream content, Options options) {
        if (content == null) throw new BaobabValidationException("There is no content to store for " + fileName + ".");
        Path spool = null;
        try {
            spool = Files.createTempFile("baobab-file-", ".part");
            Files.copy(content, spool, StandardCopyOption.REPLACE_EXISTING);
            return store(fileName, spool, options);
        } catch (IOException failed) {
            throw new BaobabPersistenceException("Could not read the content of " + fileName + ": " + failed.getMessage(), failed);
        } finally {
            if (spool != null) try { Files.deleteIfExists(spool); } catch (IOException ignored) { }
        }
    }

    /** {@link #storeGeneratedPrivate(String, String, java.nio.file.Path)} in a folder, such as "exports", which retention jobs can clear. */
    public BaobabStoredMediaResponse storeGeneratedPrivate(String fileName, String contentType, Path content, String folder) {
        BaobabStoredMediaResponse stored = storeFile(BaobabConstants.Resources.FILE, null, null, true, folder, null,
                fileName, fileName, contentType, new PathContentSource(content, fileName, contentType));
        BaobabFileDescriptor descriptor = requireDescriptor(UUID.fromString(stored.fileId()));
        GenericDocument document = descriptor.document();
        document.getData().put(BaobabConstants.FileFields.ATTACHED_TO_TYPE, null);
        document.getData().put(BaobabConstants.FileFields.ATTACHED_TO_ID, null);
        baobabDB.save(fileDefinition(), document);
        cacheDescriptor(descriptor);
        return toStoredMedia(descriptor);
    }

    public BaobabStoredMediaResponse uploadInline(BaobabInlineFileUploadCommand command) {
        if (command == null) {
            throw new BaobabValidationException("Inline file upload command is required");
        }
        if (command.content() == null || command.content().length == 0) {
            throw new BaobabValidationException("Inline file upload requires content bytes");
        }
        String fileName = command.fileName() == null || command.fileName().isBlank()
                ? "attachment.bin"
                : command.fileName().trim();
        String contentType = command.contentType() == null || command.contentType().isBlank()
                ? MediaType.APPLICATION_OCTET_STREAM_VALUE
                : command.contentType().trim();
        var rules = checkUpload(fileName, command.content().length);
        byte[] content = rules != null && rules.removeImageLocation() && photo(contentType, fileName)
                ? ImageLocation.remove(command.content()) : command.content();
        return storeFile(
                command.documentType(),
                command.documentId(),
                command.attachmentDraftId(),
                command.privateFile(),
                command.folderPath(),
                command.storageProvider(),
                fileName,
                fileName,
                contentType,
                new ByteArrayContentSource(content, fileName, contentType));
    }

    /** What a file belongs to and who uploaded it, so callers can decide who may read it. */
    public FileAccess access(UUID fileId) {
        BaobabFileDescriptor descriptor = requireDescriptor(fileId);
        GenericDocument document = descriptor.document();
        Object type = document.getData().get(BaobabConstants.FileFields.ATTACHED_TO_TYPE);
        Object id = document.getData().get(BaobabConstants.FileFields.ATTACHED_TO_ID);
        Object draft = document.getData().get(BaobabConstants.FileFields.ATTACHMENT_DRAFT_ID);
        if (draft != null && !draft.toString().isBlank() && draft.equals(id)) {
            return new FileAccess(null, null, document.getOwner(), descriptor.privateFile());
        }
        return new FileAccess(type == null || type.toString().isBlank() ? null : type.toString(),
                id == null || id.toString().isBlank() ? null : id.toString(), document.getOwner(),
                descriptor.privateFile());
    }

    /** A file's attachment target, absent while it is still a draft, its uploader, and whether it is private. */
    public record FileAccess(String attachedToType, String attachedToId, String owner, boolean privateFile) {
    }

    public BaobabStoredMediaResponse getMedia(UUID fileId) {
        return toStoredMedia(requireDescriptor(fileId));
    }

    @Override
    public Opened open(String fileId) {
        UUID id = fileIdOf(fileId).orElseThrow(() -> new BaobabNotFoundException("File", String.valueOf(fileId)));
        BaobabFileDescriptor descriptor;
        try {
            descriptor = requireDescriptor(id);
        } catch (BaobabNotFoundException missing) {
            throw new BaobabNotFoundException("File", id.toString());
        }
        // A file the caller may not read is not found, as in Desk and REST, so its existence is not revealed.
        if (readAccess != null && !readAccess.readable(id)) throw new BaobabNotFoundException("File", id.toString());
        try {
            InputStream content = storageProviderRegistry.get(descriptor.storageProvider()).load(descriptor.storagePath()).getInputStream();
            Object size = descriptor.document().getData().get(BaobabConstants.FileFields.FILE_SIZE);
            return new Opened(id.toString(), resolveDownloadFileName(id), safeMediaType(descriptor.contentType()).toString(),
                    size instanceof Number number ? number.longValue() : -1, content);
        } catch (IOException unreadable) {
            throw new BaobabPersistenceException("The content of file " + id + " could not be read.", unreadable);
        }
    }

    @Override
    public Stored fetch(Fetch fetch, Options options) {
        if (fetch == null) throw new BaobabValidationException("Say which address to fetch.");
        Options given = options == null ? Options.none() : options;
        FileFetcher.Download download = FileFetcher.download(fetch);
        try {
            if ((given.contentType() == null || given.contentType().isBlank()) && download.contentType() != null
                    && !download.contentType().isBlank() && !MediaType.APPLICATION_OCTET_STREAM_VALUE.equals(download.contentType()))
                given = given.contentType(download.contentType());
            return store(download.name(), download.file(), given);
        } finally {
            try {
                Files.deleteIfExists(download.file());
            } catch (IOException ignored) {
                // The temporary file is in the system's temporary folder and is cleared with it.
            }
        }
    }

    public Resource loadContent(UUID fileId) {
        BaobabFileDescriptor descriptor = requireDescriptor(fileId);
        return storageProviderRegistry.get(descriptor.storageProvider()).load(descriptor.storagePath());
    }

    public MediaType resolveMediaType(UUID fileId) {
        BaobabFileDescriptor descriptor = requireDescriptor(fileId);
        return safeMediaType(descriptor.contentType());
    }

    public String resolveDownloadFileName(UUID fileId) {
        return requireDescriptor(fileId).document().getData().get(BaobabConstants.FileFields.FILE_NAME).toString();
    }

    public void requirePublicFile(UUID fileId) {
        BaobabFileDescriptor descriptor = requireDescriptor(fileId);
        if (descriptor.privateFile()) {
            throw new BaobabNotFoundException("Public file", fileId.toString());
        }
    }

    public int rebindDraftAttachments(String documentType, String attachmentDraftId, UUID documentId) {
        if (attachmentDraftId == null || attachmentDraftId.isBlank() || documentId == null) {
            return 0;
        }
        // Every file on the draft, a page at a time.
        List<FilterCriterion> onDraft = List.of(
                new FilterCriterion(BaobabConstants.FileFields.ATTACHED_TO_TYPE, SqlFilterOperator.EQ, documentType),
                new FilterCriterion(BaobabConstants.FileFields.ATTACHED_TO_ID, SqlFilterOperator.EQ, attachmentDraftId));
        int[] rebound = {0};
        String actor = currentActor();
        BaobabPages.each((filters, order, size) -> baobabDB.getList(fileDefinition(), filters, order, size, 0),
                onDraft, BaobabPages.defaultSize(), page -> {
            for (BaobabDocument attachment : page) {
                GenericDocument fileDocument = (GenericDocument) attachment;
                // Only the caller's own uploads that are still drafts move; files of a saved record never do.
                if (!attachmentDraftId.equals(String.valueOf(fileDocument.getData().get(BaobabConstants.FileFields.ATTACHMENT_DRAFT_ID)))
                        || !actor.equals(fileDocument.getOwner())) {
                    continue;
                }
                fileDocument.getData().put(BaobabConstants.FileFields.ATTACHED_TO_ID, documentId.toString());
                fileDocument.getData().remove(BaobabConstants.FileFields.ATTACHMENT_DRAFT_ID);
                baobabDB.save(fileDefinition(), fileDocument);
                cacheDescriptor(toDescriptor(fileDocument));
                rebound[0]++;
            }
        });
        return rebound[0];
    }

    private void validateUploadCommand(BaobabFileUploadCommand command, MultipartFile multipartFile) {
        if (command == null) {
            throw new BaobabValidationException("File upload command is required");
        }
        if (command.documentType() == null || command.documentType().isBlank()) {
            throw new BaobabValidationException("Document type is required for file upload");
        }
        if (multipartFile == null || multipartFile.isEmpty()) {
            throw new BaobabValidationException("File upload requires a non-empty file");
        }
        // Plain refusals for names a store cannot keep, before anything touches storage.
        String fileName = multipartFile.getOriginalFilename();
        if (fileName != null && (fileName.length() > 200 || fileName.chars().anyMatch(c -> c < 32 || c == 127)))
            throw new BaobabValidationException("Use a file name of up to 200 characters, without control characters.");
        String folder = command.folderPath();
        if (folder != null && !folder.isBlank() && (folder.length() > 200 || folder.contains("..")
                || !folder.matches("[A-Za-z0-9 _./-]+") || Arrays.stream(folder.split("/")).anyMatch(part -> part.length() > 64)))
            throw new BaobabValidationException("A folder uses letters, digits, spaces, '_', '-', '.' and '/', with parts of up to 64 characters.");
        if (command.storageProvider() != null && !command.storageProvider().isBlank()) {
            try { storageProviderRegistry.get(command.storageProvider()); }
            catch (BaobabConfigurationException unknown) {
                throw new BaobabValidationException("There is no file store named " + command.storageProvider() + ".");
            }
        }
        if (BaobabConstants.Resources.FILE.equals(command.documentType())) {
            return;
        }
        if ((command.documentId() == null || command.documentId().isBlank())
                && (command.attachmentDraftId() == null || command.attachmentDraftId().isBlank())) {
            throw new BaobabValidationException("File upload requires a document id or attachment draft id");
        }
    }

    private String resolveAttachmentTarget(BaobabFileUploadCommand command) {
        if (command.documentId() != null && !command.documentId().isBlank()) {
            return command.documentId();
        }
        return command.attachmentDraftId();
    }

    private BResourceDefinition fileDefinition() {
        return resourceRegistry.find(BaobabConstants.Resources.FILE)
                .orElseThrow(() -> new BaobabConfigurationException("File metadata is not registered"));
    }

    private BaobabFileDescriptor requireDescriptor(UUID fileId) {
        return Optional.ofNullable(fileCache.get(fileId.toString(), BaobabFileDescriptor.class))
                .or(() -> findFileDocument(fileId).map(this::toDescriptor))
                .map(descriptor -> {
                    cacheDescriptor(descriptor);
                    return descriptor;
                })
                .orElseThrow(() -> new BaobabNotFoundException("File", fileId.toString()));
    }

    private Optional<GenericDocument> findFileDocument(UUID fileId) {
        return baobabDB.getDocumentById(fileDefinition(), fileId)
                .map(document -> (GenericDocument) document);
    }

    private void cacheDescriptor(BaobabFileDescriptor descriptor) {
        fileCache.put(descriptor.document().getId().toString(), descriptor);
    }

    private BaobabFileDescriptor toDescriptor(GenericDocument document) {
        return new BaobabFileDescriptor(
                document,
                stringValue(document.getData().get(BaobabConstants.FileFields.STORAGE_PROVIDER), BaobabConstants.FileStorage.DEFAULT_PROVIDER),
                stringValue(document.getData().get(BaobabConstants.FileFields.STORAGE_PATH), null),
                stringValue(document.getData().get(BaobabConstants.FileFields.CONTENT_TYPE), MediaType.APPLICATION_OCTET_STREAM_VALUE),
                Boolean.TRUE.equals(document.getData().get(BaobabConstants.FileFields.IS_PRIVATE)));
    }

    private BaobabStoredMediaResponse toStoredMedia(BaobabFileDescriptor descriptor) {
        GenericDocument document = descriptor.document();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put(BaobabConstants.FileFields.ATTACHED_TO_TYPE, document.getData().get(BaobabConstants.FileFields.ATTACHED_TO_TYPE));
        metadata.put(BaobabConstants.FileFields.ATTACHED_TO_ID, document.getData().get(BaobabConstants.FileFields.ATTACHED_TO_ID));
        metadata.put(BaobabConstants.FileFields.IS_PRIVATE, descriptor.privateFile());
        metadata.put(BaobabConstants.FileFields.STORAGE_PROVIDER, descriptor.storageProvider());
        metadata.put(BaobabConstants.FileFields.FOLDER_PATH, document.getData().get(BaobabConstants.FileFields.FOLDER_PATH));
        metadata.put(BaobabConstants.FileFields.ORIGINAL_FILE_NAME, document.getData().get(BaobabConstants.FileFields.ORIGINAL_FILE_NAME));
        return new BaobabStoredMediaResponse(
                stringValue(document.getData().get(BaobabConstants.FileFields.FILE_NAME), document.getName()),
                resolvePrimaryUrl(document, descriptor.privateFile()),
                longValue(document.getData().get(BaobabConstants.FileFields.FILE_SIZE)),
                descriptor.contentType(),
                document.getId().toString(),
                metadata,
                resolveDownloadUrl(document.getId()));
    }

    private String resolvePrimaryUrl(GenericDocument document, boolean privateFile) {
        if (privateFile) {
            return resolvePrivateContentUrl(document.getId(), document.getTenantId());
        }
        return qualifyPublicUrl(BaobabConstants.FileStorage.PUBLIC_ROUTE_PREFIX
                + "/"
                + document.getTenantId()
                + "/"
                + document.getId()
                + "/"
                + urlEncode(stringValue(document.getData().get(BaobabConstants.FileFields.FILE_NAME), document.getName())));
    }

    private String resolvePrivateContentUrl(UUID fileId, String tenantId) {
        return contextPath() + BaobabConstants.FileStorage.PRIVATE_CONTENT_ROUTE_PREFIX
                + "/"
                + fileId
                + "/content?"
                + BaobabConstants.FileStorage.QUERY_PARAM_TENANT
                + "="
                + urlEncode(tenantId);
    }

    private String resolveDownloadUrl(UUID fileId) {
        GenericDocument document = requireDescriptor(fileId).document();
        return contextPath() + BaobabConstants.FileStorage.PRIVATE_CONTENT_ROUTE_PREFIX
                + "/"
                + fileId
                + "/download?"
                + BaobabConstants.FileStorage.QUERY_PARAM_TENANT
                + "="
                + urlEncode(document.getTenantId());
    }

    private String qualifyPublicUrl(String relativePath) {
        if (properties.getPublicBaseUrl() == null || properties.getPublicBaseUrl().isBlank()) {
            return contextPath() + relativePath;
        }
        return properties.getPublicBaseUrl().replaceAll("/+$", "") + relativePath;
    }

    private String contextPath() {
        var attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet
                ? servlet.getRequest().getContextPath() : "";
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private MediaType safeMediaType(String contentType) {
        try {
            return MediaType.parseMediaType(contentType);
        } catch (Exception exception) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        return Long.parseLong(value.toString());
    }

    private String stringValue(Object value, String fallback) {
        return value == null ? fallback : value.toString();
    }

    private String currentActor() {
        return TenantContext.current().map(execution -> execution.userId())
                .filter(value -> value != null && !value.isBlank()).orElse(BaobabConstants.DEFAULT_ACTOR);
    }

    private BaobabStoredMediaResponse storeFile(
            String documentType,
            String documentId,
            String attachmentDraftId,
            boolean privateFile,
            String folderPath,
            String storageProvider,
            String originalFileName,
            String storedFileName,
            String contentType,
            MultipartFile contentSource) {
        BaobabFileUploadCommand command = new BaobabFileUploadCommand(
                documentType,
                documentId,
                attachmentDraftId,
                privateFile,
                folderPath,
                storageProvider);
        validateUploadCommand(command, contentSource);

        UUID fileId = UUID.randomUUID();
        String actor = currentActor();
        String tenantId = Baobab.tenant();
        String documentLinkId = resolveAttachmentTarget(command);
        if (documentLinkId == null || documentLinkId.isBlank()) {
            documentLinkId = fileId.toString();
        }

        BaobabFileStorageProvider provider = storageProviderRegistry.get(command.storageProvider());
        BaobabFileStorageProvider.StoredFile storedFile = provider.store(new BaobabFileStorageProvider.StorageRequest(
                fileId.toString(),
                tenantId,
                storedFileName,
                contentType,
                command.privateFile(),
                command.folderPath(),
                contentSource.getSize(),
                contentSource));

        GenericDocument document = new GenericDocument();
        Instant now = Instant.now();
        document.setId(fileId);
        document.setName(fileId.toString());
        document.setTenantId(tenantId);
        document.setOwner(actor);
        document.setCreatedBy(actor);
        document.setModifiedBy(actor);
        document.setCreatedAt(now);
        document.setModifiedAt(now);
        document.setDocstatus(BaobabConstants.DOCSTATUS_DRAFT);
        document.setVersion(0L);
        document.setResourceType(BaobabConstants.Resources.FILE);
        document.getData().put(BaobabConstants.FileFields.FILE_NAME, storedFile.fileName());
        document.getData().put(BaobabConstants.FileFields.IS_PRIVATE, storedFile.privateFile());
        document.getData().put(BaobabConstants.FileFields.ATTACHED_TO_TYPE, command.documentType());
        document.getData().put(BaobabConstants.FileFields.ATTACHED_TO_ID, documentLinkId);
        document.getData().put(BaobabConstants.FileFields.STORAGE_PROVIDER, storedFile.providerKey());
        document.getData().put(BaobabConstants.FileFields.STORAGE_PATH, storedFile.storagePath());
        document.getData().put(BaobabConstants.FileFields.CONTENT_TYPE, storedFile.contentType());
        document.getData().put(BaobabConstants.FileFields.FILE_SIZE, storedFile.size());
        String folder = BaobabFiles.folderPath(command.folderPath());
        document.getData().put(BaobabConstants.FileFields.FOLDER_PATH, folder.isEmpty() ? null : folder);
        document.getData().put(BaobabConstants.FileFields.ORIGINAL_FILE_NAME, originalFileName);
        if (command.attachmentDraftId() != null && !command.attachmentDraftId().isBlank()) {
            document.getData().put(BaobabConstants.FileFields.ATTACHMENT_DRAFT_ID, command.attachmentDraftId());
        }
        document.getData().put(BaobabConstants.FileFields.FILE_URL, resolvePrimaryUrl(document, storedFile.privateFile()));

        baobabDB.save(fileDefinition(), document);
        BaobabFileDescriptor descriptor = toDescriptor(document);
        cacheDescriptor(descriptor);
        return toStoredMedia(descriptor);
    }

    private static final class ByteArrayContentSource implements MultipartFile {
        private final byte[] content;
        private final String fileName;
        private final String contentType;

        private ByteArrayContentSource(byte[] content, String fileName, String contentType) {
            this.content = content;
            this.fileName = fileName;
            this.contentType = contentType;
        }

        @Override
        public String getName() {
            return fileName;
        }

        @Override
        public String getOriginalFilename() {
            return fileName;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public boolean isEmpty() {
            return content.length == 0;
        }

        @Override
        public long getSize() {
            return content.length;
        }

        @Override
        public byte[] getBytes() {
            return content.clone();
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(content);
        }

        @Override
        public void transferTo(File dest) throws IOException, IllegalStateException {
            Files.write(dest.toPath(), content);
        }
    }

    private static final class PathContentSource implements MultipartFile {
        private final Path content;
        private final String fileName;
        private final String contentType;

        private PathContentSource(Path content, String fileName, String contentType) {
            this.content = content;
            this.fileName = fileName;
            this.contentType = contentType;
        }

        @Override public String getName() { return fileName; }
        @Override public String getOriginalFilename() { return fileName; }
        @Override public String getContentType() { return contentType; }
        @Override public boolean isEmpty() { return getSize() == 0; }
        @Override public long getSize() {
            try { return Files.size(content); } catch (IOException e) { return 0; }
        }
        @Override public byte[] getBytes() throws IOException { return Files.readAllBytes(content); }
        @Override public InputStream getInputStream() throws IOException { return Files.newInputStream(content); }
        @Override public void transferTo(File dest) throws IOException {
            Files.copy(content, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final class MultipartFileContentSource implements MultipartFile {
        private final MultipartFile delegate;

        private MultipartFileContentSource(MultipartFile delegate) {
            this.delegate = delegate;
        }

        @Override
        public String getName() {
            return delegate.getName();
        }

        @Override
        public String getOriginalFilename() {
            return delegate.getOriginalFilename();
        }

        @Override
        public String getContentType() {
            return delegate.getContentType();
        }

        @Override
        public boolean isEmpty() {
            return delegate.isEmpty();
        }

        @Override
        public long getSize() {
            return delegate.getSize();
        }

        @Override
        public byte[] getBytes() throws IOException {
            return delegate.getBytes();
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return delegate.getInputStream();
        }

        @Override
        public void transferTo(File dest) throws IOException, IllegalStateException {
            delegate.transferTo(dest);
        }
    }
}
