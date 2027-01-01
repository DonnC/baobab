package com.baobab.server.files;

import com.baobab.core.files.BaobabFileStorageProvider;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.BaobabFileStorageProperties;
import java.io.InputStream;
import java.nio.file.StandardCopyOption;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.ZoneOffset;

public class FilesystemBaobabFileStorageProvider implements BaobabFileStorageProvider {

    private final Path rootPath;

    public FilesystemBaobabFileStorageProvider(BaobabFileStorageProperties properties) {
        this.rootPath = Paths.get(properties.getRootPath()).toAbsolutePath().normalize();
    }

    public FilesystemBaobabFileStorageProvider(Path rootPath) {
        this.rootPath = rootPath.toAbsolutePath().normalize();
    }

    @Override
    public String key() {
        return BaobabConstants.FileStorage.DEFAULT_PROVIDER;
    }

    @Override
    public StoredFile store(StorageRequest request) {
        try {
            String sanitizedFileName = sanitizeFileName(request.fileName());
            String normalizedFolder = normalizeFolderPath(request.folderPath());
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            Path relativePath = Paths.get(
                    request.tenantId(),
                    request.privateFile() ? "private" : "public",
                    normalizedFolder,
                    String.valueOf(today.getYear()),
                    "%02d".formatted(today.getMonthValue()),
                    request.fileId() + "-" + sanitizedFileName);
            Path targetPath = rootPath.resolve(relativePath).normalize();
            verifyInsideRoot(targetPath);
            Files.createDirectories(targetPath.getParent());
            try (InputStream content = request.content().getInputStream()) {
                Files.copy(content, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
            return new StoredFile(
                    key(),
                    relativePath.toString().replace('\\', '/'),
                    sanitizedFileName,
                    request.contentType(),
                    request.size(),
                    request.privateFile());
        } catch (IOException exception) {
            throw new BaobabPersistenceException("Failed to store uploaded file", exception);
        }
    }

    @Override
    public Resource load(String storagePath) {
        Path resolvedPath = rootPath.resolve(storagePath).normalize();
        verifyInsideRoot(resolvedPath);
        if (!Files.exists(resolvedPath)) {
            throw new BaobabPersistenceException("Stored file does not exist: " + storagePath);
        }
        return new FileSystemResource(resolvedPath);
    }

    @Override
    public void delete(String storagePath) {
        Path resolvedPath = rootPath.resolve(storagePath).normalize();
        verifyInsideRoot(resolvedPath);
        try {
            Files.deleteIfExists(resolvedPath);
        } catch (IOException exception) {
            throw new BaobabPersistenceException("Failed to delete stored file", exception);
        }
    }

    private void verifyInsideRoot(Path targetPath) {
        if (!targetPath.startsWith(rootPath)) {
            throw new BaobabPersistenceException("Illegal file storage path outside Baobab root");
        }
    }

    private String normalizeFolderPath(String folderPath) {
        if (folderPath == null || folderPath.isBlank()) {
            return BaobabConstants.FileStorage.DEFAULT_FOLDER;
        }
        String normalized = folderPath.replace('\\', '/').trim();
        normalized = normalized.replaceAll("/+", "/");
        normalized = normalized.replaceAll("^/+", "");
        normalized = normalized.replaceAll("/+$", "");
        if (normalized.contains("..")) {
            throw new BaobabPersistenceException("Folder path cannot contain parent traversal");
        }
        return normalized.isBlank() ? BaobabConstants.FileStorage.DEFAULT_FOLDER : normalized;
    }

    private String sanitizeFileName(String fileName) {
        String candidate = fileName == null || fileName.isBlank() ? "upload.bin" : fileName.trim();
        candidate = candidate.replace('\\', '_').replace('/', '_');
        candidate = candidate.replaceAll("[^A-Za-z0-9._-]", "_");
        return candidate.isBlank() ? "upload.bin" : candidate;
    }
}
