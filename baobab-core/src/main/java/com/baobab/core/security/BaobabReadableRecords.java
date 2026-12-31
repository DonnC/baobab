package com.baobab.core.security;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What the current user may read of a document type, for an app's own SQL: reports, totals and joins that a document
 * list cannot express. The same permission, record scopes, shares and field policies apply as in REST and Desk.
 *
 * <pre>{@code
 * var tasks = Baobab.readable("Task");
 * var ids = tasks.ids();
 * jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Task") + " t WHERE t.id IN (" + ids.sql() + ")",
 *         Long.class, ids.parameters().toArray());
 * }</pre>
 */
@Component
public class BaobabReadableRecords {
    private final BaobabRecordAccess access;
    private final BaobabFieldPolicies policies;
    private final BResourceRegistry registry;
    private final BaobabListQueryPlanner planner;
    private final DocumentService<BaobabDocument> documents;

    public BaobabReadableRecords(BaobabRecordAccess access, BaobabFieldPolicies policies, BResourceRegistry registry,
            BaobabListQueryPlanner planner, DocumentService<BaobabDocument> documents) {
        this.access = access;
        this.policies = policies;
        this.registry = registry;
        this.planner = planner;
        this.documents = documents;
    }

    /** Throws {@link BaobabPermissionDeniedException} (403) when the current user reads no records of this type. */
    public Readable of(String documentType) {
        BResourceDefinition definition = registry.getRequired(documentType);
        if (!access.canReach(documentType, BaobabRecordAccess.READ)) {
            throw new BaobabPermissionDeniedException("Not permitted to read " + documentType);
        }
        return new Readable(definition);
    }

    /** One document type as the current user may read it. */
    public class Readable {
        private final BResourceDefinition definition;

        private Readable(BResourceDefinition definition) {
            this.definition = definition;
        }

        /** SQL selecting the ids of the records within reach, with its parameters, to use as {@code id IN (...)}. */
        public ListQueryPlan ids() {
            return planner.planIdQuery(definition, conditions(), definition.tenantScoped() ? TenantContext.requireTenantId() : null);
        }

        /** Fields hidden or masked for this user. Do not filter, sort, search or count by them. */
        public Set<String> hiddenFields() {
            return policies.unreadableFields(definition);
        }

        /** The records with these ids that are within reach, by id, in the given order, with field policies applied. */
        public Map<UUID, Map<String, Object>> load(Collection<UUID> ids) {
            Map<UUID, Map<String, Object>> found = new LinkedHashMap<>();
            if (ids.isEmpty()) {
                return found;
            }
            List<FilterCriterion> filters = new ArrayList<>(conditions());
            filters.add(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN, List.copyOf(Set.copyOf(ids))));
            String type = definition.resourceName();
            Map<UUID, Map<String, Object>> unordered = new LinkedHashMap<>();
            for (BaobabDocument document : documents.getList(type, filters, ids.size(), 0)) {
                unordered.put(BaobabUuidUtils.toUuid(document.getId()),
                        policies.beforeResponse(type, new LinkedHashMap<>(documents.toDocumentMap(type, document))));
            }
            ids.forEach(id -> {
                if (unordered.containsKey(id)) found.put(id, unordered.get(id));
            });
            return found;
        }

        /** Ids of up to {@code limit} records within reach that match these conditions, beside the user's own limits. */
        public List<UUID> idsWhere(List<FilterCriterion> where, int limit) {
            List<FilterCriterion> filters = new ArrayList<>(conditions());
            filters.addAll(where);
            return documents.getList(definition.resourceName(), filters, limit, 0).stream()
                    .map(document -> BaobabUuidUtils.toUuid(document.getId())).toList();
        }

        private List<FilterCriterion> conditions() {
            return access.conditions(definition.resourceName(), BaobabRecordAccess.READ);
        }
    }
}
