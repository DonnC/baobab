package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.*;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Optional lean list response; policies that inspect other values retain the full-record path. */
@Service
@RequiredArgsConstructor
public class DocumentListProjection {
    private final BResourceRegistry registry;
    private final BaobabListQueryPlanner planner;
    private final BaobabDB db;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabFieldPolicies policies;
    private final BaobabDocumentResponseFormatter formatter;

    @Transactional(readOnly=true)
    public List<Map<String,Object>> read(String type, String selection, List<FilterCriterion> filters, ListOrder order, int limit, int offset) {
        var definition = registry.getRequired(type);
        var fields = planner.validateProjection(definition, Arrays.stream(selection.split(",", -1)).map(String::trim).toList());
        List<Map<String,Object>> rows;
        if (!definition.virtualDocument() && definition.persistenceAdapter() == null && !policies.requiresFullRecord()
                && !showsHistory(type, fields))
            rows = db.getProjectedList(definition, filters, order, fields, limit, offset);
        else rows = documents.getList(type, filters, order, limit, offset).stream().map(doc -> documents.toDocumentMap(type, doc)).toList();
        return rows.stream().map(row -> {
            Map<String,Object> safe = new LinkedHashMap<>(formatter.format(type, row));
            safe.keySet().retainAll(fields);
            return safe;
        }).toList();
    }

    /** Which changes a Version may show depends on its source type, which the caller may not have selected. */
    private static boolean showsHistory(String type, List<String> fields) {
        return BaobabConstants.Resources.VERSION.equals(type) && fields.contains(BaobabConstants.VersionFields.CHANGES);
    }
}
