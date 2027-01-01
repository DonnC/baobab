package com.baobab.server.backup;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The Backup document: the site's backups as read-only records, so Desk's list, filters and paging, and the document
 * API, work for them like for any other document. Records come from the destination and the backup runs each time;
 * nothing is stored twice, so a backup removed at the destination, or made by the command line, shows as it is.
 * Only System Managers of the main workspace see them, as with the rest of the backups API.
 */
@Component
class BackupDocuments implements DocumentPersistenceAdapter {
    private static final Set<String> FILTERS = Set.of("name", "state", "made_by", "uploaded_files", "background_job");
    /** Looked up when first used: SiteBackups needs the job manager, which needs the document adapters. */
    private final ObjectProvider<SiteBackups> siteBackups;

    BackupDocuments(ObjectProvider<SiteBackups> siteBackups) {
        this.siteBackups = siteBackups;
    }

    private List<SiteBackups.BackupRecord> records() {
        return siteBackups.getObject().records();
    }

    @Override
    public String key() {
        return "backups";
    }

    @Override
    public <T extends BaobabDocument> List<T> getList(BResourceDefinition definition, Class<T> type, List<FilterCriterion> filters, int limit, int offset) {
        return records().stream().filter(matching(filters)).skip(Math.max(offset, 0)).limit(Math.max(limit, 1))
                .map(record -> document(type, record)).toList();
    }

    @Override
    public OptionalLong count(BResourceDefinition definition, List<FilterCriterion> filters) {
        return OptionalLong.of(records().stream().filter(matching(filters)).count());
    }

    @Override
    public <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> type, String name) {
        return records().stream().filter(record -> record.name().equals(name)).findFirst().map(record -> document(type, record));
    }

    @Override
    public <T extends BaobabDocument> Optional<T> findById(BResourceDefinition definition, Class<T> type, UUID id) {
        return records().stream().filter(record -> idOf(record).equals(id)).findFirst().map(record -> document(type, record));
    }

    @Override
    public <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> type, T document) {
        throw new BaobabPermissionDeniedException("Backups are made by the schedule or Back up now, and removed by the keeping rules.");
    }

    @Override
    public void delete(BResourceDefinition definition, Class<? extends BaobabDocument> type, String name) {
        throw new BaobabPermissionDeniedException("Backups are made by the schedule or Back up now, and removed by the keeping rules.");
    }

    /** Equality filters on a few fields; anything else is refused rather than silently ignored. */
    private static Predicate<SiteBackups.BackupRecord> matching(List<FilterCriterion> filters) {
        Predicate<SiteBackups.BackupRecord> all = record -> true;
        for (FilterCriterion filter : filters == null ? List.<FilterCriterion>of() : filters) {
            if (filter.operator() != SqlFilterOperator.EQ || !FILTERS.contains(filter.field())) {
                throw new BaobabValidationException("Backups can be filtered only by " + String.join(", ", FILTERS.stream().sorted().toList()) + ".");
            }
            String wanted = String.valueOf(filter.value());
            all = all.and(record -> wanted.equals(values(record).get(filter.field()) == null ? null : String.valueOf(values(record).get(filter.field()))));
        }
        return all;
    }

    private static Map<String, Object> values(SiteBackups.BackupRecord record) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", record.name());
        values.put("made_at", record.madeAt() == null ? null : record.madeAt().toString());
        values.put("state", record.state());
        values.put("size", record.bytes() > 0 ? size(record.bytes()) : null);
        values.put("uploaded_files", record.uploadedFiles());
        values.put("made_by", record.madeBy());
        values.put("encrypted", record.encrypted() ? 1 : 0);
        values.put("needs", record.needs().isEmpty() ? null : String.join("\n", record.needs()));
        values.put("message", record.message());
        values.put("background_job", record.job());
        values.values().removeIf(Objects::isNull);
        return values;
    }

    private static <T extends BaobabDocument> T document(Class<T> type, SiteBackups.BackupRecord record) {
        GenericDocument document = new GenericDocument();
        document.setName(record.name());
        document.setId(idOf(record));
        document.setTenantId(TenantContext.requireTenantId());
        Map<String, Object> values = values(record);
        values.remove("name");
        document.setData(values);
        document.setCreatedAt(record.madeAt());
        document.setModifiedAt(record.madeAt());
        return type.cast(document);
    }

    private static UUID idOf(SiteBackups.BackupRecord record) {
        return UUID.nameUUIDFromBytes(("backup:" + record.name()).getBytes(StandardCharsets.UTF_8));
    }

    static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format("%.1f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format("%.1f MB", bytes / (double) (1L << 20));
        return Math.max(1, Math.round(bytes / 1024.0)) + " KB";
    }
}
