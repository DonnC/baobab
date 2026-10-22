package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _File extends BaobabDocument {

    private String fileName;
    private String fileUrl;
    private Boolean isPrivate;
    private String attachedToDoctype;
    private String attachedToId;

    public String getStorageProvider() {
        return readDataValue("storage_provider", String.class);
    }

    public void setStorageProvider(String storageProvider) {
        putDataValue("storage_provider", storageProvider);
    }

    public String getStoragePath() {
        return readDataValue("storage_path", String.class);
    }

    public void setStoragePath(String storagePath) {
        putDataValue("storage_path", storagePath);
    }

    public String getContentType() {
        return readDataValue("content_type", String.class);
    }

    public void setContentType(String contentType) {
        putDataValue("content_type", contentType);
    }

    public Integer getFileSize() {
        return readDataValue("file_size", Integer.class);
    }

    public void setFileSize(Integer fileSize) {
        putDataValue("file_size", fileSize);
    }

    public String getFolderPath() {
        return readDataValue("folder_path", String.class);
    }

    public void setFolderPath(String folderPath) {
        putDataValue("folder_path", folderPath);
    }

    public String getOriginalFileName() {
        return readDataValue("original_file_name", String.class);
    }

    public void setOriginalFileName(String originalFileName) {
        putDataValue("original_file_name", originalFileName);
    }

    public String getAttachmentDraftId() {
        return readDataValue("attachment_draft_id", String.class);
    }

    public void setAttachmentDraftId(String attachmentDraftId) {
        putDataValue("attachment_draft_id", attachmentDraftId);
    }
}
