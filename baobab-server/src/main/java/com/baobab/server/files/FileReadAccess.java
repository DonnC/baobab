package com.baobab.server.files;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Who may read a file. A public file: anyone. A private file: whoever may read the record it is attached to, within
 * their record scope; a draft not yet attached, its uploader; and anyone the file itself is shared with. Files are
 * looked up in the caller's workspace only.
 */
@Component
public class FileReadAccess {
    private final BaobabFileService files;
    private final BaobabSecurityService security;
    private final BaobabRecordAccess access;
    private final BResourceRegistry registry;
    private final BaobabDB database;

    public FileReadAccess(BaobabFileService files, BaobabSecurityService security, BaobabRecordAccess access,
            BResourceRegistry registry, BaobabDB database) {
        this.files = files;
        this.security = security;
        this.access = access;
        this.registry = registry;
        this.database = database;
    }

    /** Whether the current user may read the file; a missing file is not readable. */
    public boolean readable(UUID fileId) {
        if (TenantContext.current().map(TenantExecution::systemMode).orElse(false)) return true;
        BaobabFileService.FileAccess file = files.access(fileId);
        return !file.privateFile() || throughItsRecord(file) || access.sharedWithMe(BaobabConstants.Resources.FILE, fileId.toString());
    }

    /** Whether the current user reaches the file without a share of it, and so may share it. */
    public boolean directly(UUID fileId) {
        if (TenantContext.current().map(TenantExecution::systemMode).orElse(false)) return true;
        return throughItsRecord(files.access(fileId));
    }

    /** Whether the current user reaches the file without a share of the file itself: the uploader, or a reader of its record. */
    public boolean throughItsRecord(BaobabFileService.FileAccess file) {
        if (file.attachedToType() == null) {
            String caller = TenantContext.current().map(TenantExecution::userId).orElse(null);
            return caller != null && caller.equalsIgnoreCase(file.owner());
        }
        String type = file.attachedToType();
        if (registry.find(type).isEmpty() || !access.canReach(type, BaobabRecordAccess.READ)) return false;
        BaobabDocument record = BaobabUuidUtils.parseUuid(file.attachedToId())
                .flatMap(id -> database.getDocumentById(registry.getRequired(type), id)).orElse(null);
        // A file whose record is gone stays with those who read every record of its type.
        return record != null ? access.within(type, BaobabRecordAccess.READ, record)
                : security.hasDocumentPermission(type, BaobabRecordAccess.READ) && access.conditions(type, BaobabRecordAccess.READ).isEmpty();
    }
}
