package com.baobab.core.service;

import com.baobab.core.document.File;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class FileService extends DocumentService<File> {

    public FileService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, File.class);
    }

    @Override
    protected void beforeValidate(File doc) {
        doc.setFileName(requireTrimmed(doc.getFileName(), "File name"));
        doc.setFileUrl(requireTrimmed(doc.getFileUrl(), "File url"));
        doc.setAttachedToDoctype(requireTrimmed(doc.getAttachedToDoctype(), "Attached document type"));
        doc.setAttachedToId(requireTrimmed(doc.getAttachedToId(), "Attached document id"));
        if (doc.getIsPrivate() == null) {
            doc.setIsPrivate(Boolean.TRUE);
        }
        if (doc.getStorageProvider() == null || doc.getStorageProvider().isBlank()) {
            doc.setStorageProvider(BaobabConstants.FileStorage.DEFAULT_PROVIDER);
        } else {
            doc.setStorageProvider(doc.getStorageProvider().trim());
        }
        if (doc.getFolderPath() != null) {
            doc.setFolderPath(doc.getFolderPath().trim());
        }
        if (doc.getOriginalFileName() != null) {
            doc.setOriginalFileName(doc.getOriginalFileName().trim());
        }
        if (doc.getContentType() != null) {
            doc.setContentType(doc.getContentType().trim());
        }
        if (doc.getFileSize() != null && doc.getFileSize() < 0) {
            throw new BaobabValidationException("File size cannot be negative.");
        }
    }

    private String requireTrimmed(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new BaobabValidationException(label + " is required.");
        }
        return value.trim();
    }
}
