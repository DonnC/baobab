package com.baobab.server.files;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * A File row is listed only to someone who could reach the file itself: its uploader, anyone for a public file, or
 * someone who can read the type of record it is attached to. A grant on File alone no longer lists every private file
 * in the workspace, whose names can disclose HR, legal or customer matters. Record limits on the parent record are
 * still applied when the file is opened or downloaded.
 */
@Component
public class FileListScope implements BaobabRecordScope {
    private final BaobabSecurityService security;

    public FileListScope(BaobabSecurityService security) {
        this.security = security;
    }

    @Override
    public List<FilterCriterion> conditions(String documentType) {
        if (!BaobabConstants.Resources.FILE.equals(documentType)) return List.of();
        var execution = TenantContext.current().orElse(null);
        if (execution == null || execution.systemMode()) return List.of();
        BaobabSecuritySnapshot snapshot = security.currentSnapshot();
        if (snapshot.systemMode() || snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || snapshot.roles().contains(BaobabSecurityService.ROLE_DEVELOPER)) {
            return List.of();
        }
        List<String> readable = new ArrayList<>(security.visibleDocuments());
        readable.remove(BaobabConstants.Resources.FILE);
        List<List<FilterCriterion>> groups = new ArrayList<>();
        groups.add(List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, execution.userId())));
        groups.add(List.of(new FilterCriterion("is_private", SqlFilterOperator.EQ, false)));
        if (!readable.isEmpty()) groups.add(List.of(new FilterCriterion("attached_to_type", SqlFilterOperator.IN, readable)));
        @SuppressWarnings("unchecked")
        List<FilterCriterion>[] array = groups.toArray(new List[0]);
        return List.of(FilterCriterion.anyOf(array));
    }
}
