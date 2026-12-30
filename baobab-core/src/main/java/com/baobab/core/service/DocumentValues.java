package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabFieldValues;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import tools.jackson.core.JacksonException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

/** Moves values between what callers send and a document's fields: types, links, table rows and sealed secrets. */
final class DocumentValues {

    private static final Pattern DECIDES_REQUIRED = Pattern.compile("set_df_property\\s*\\([^;]*?['\"`](?:hidden|mandatory|reqd)['\"`]");
    private static final Pattern SETS_OPTIONS = Pattern.compile("set_df_property\\s*\\([^;]*?['\"`]options['\"`]");

    private final DocumentService<?> service;

    DocumentValues(DocumentService<?> service) {
        this.service = service;
    }

    void apply(BResourceDefinition definition, BaobabDocument document, Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        Map<String, Object> incoming = new LinkedHashMap<>(values);
        for (var field : definition.fields()) {
            if (!incoming.containsKey(field.fieldname())) {
                continue;
            }
            set(document, field, incoming.remove(field.fieldname()));
        }
        incoming.forEach((fieldname, value) -> {
            if (isBaseDocumentField(fieldname)) {
                setSystemField(document, fieldname, value);
                return;
            }
            document.getData().put(fieldname, value);
        });
    }

    void set(BaobabDocument document, BFieldDefinition field, Object value) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String propertyName = toCamelCase(field.fieldname());
        Object resolvedValue = resolveIncomingFieldValue(field, value);
        if (field.fieldtype() == BFieldType.TABLE) {
            resolvedValue = resolveIncomingTableFieldValue(field, resolvedValue);
        }
        Object normalizedValue = normalizeGenericFieldValue(field, resolvedValue);
        if (wrapper.isWritableProperty(propertyName)) {
            Class<?> propertyType = wrapper.getPropertyType(propertyName);
            Object converted = convertIncomingValue(resolvedValue, propertyType);
            wrapper.setPropertyValue(propertyName, converted);
            if (field.storage() != FieldStorage.PHYSICAL) {
                if (normalizedValue == null) {
                    document.getData().remove(field.fieldname());
                } else {
                    document.getData().put(field.fieldname(), normalizedValue);
                }
            }
            return;
        }
        if (normalizedValue == null) {
            document.getData().remove(field.fieldname());
            return;
        }
        if (field.storage() == FieldStorage.PHYSICAL && document instanceof GenericDocument genericDocument) {
            genericDocument.getData().put(field.fieldname(), normalizedValue);
            return;
        }
        document.getData().put(field.fieldname(), normalizedValue);
    }

    private Object convertIncomingValue(Object value, Class<?> targetType) {
        if (value == null || targetType == null || targetType.isInstance(value)) {
            return value;
        }
        if (value instanceof String textValue && textValue.isBlank() && targetType != String.class) {
            return null;
        }
        // A form's date-and-time picker sends local time without a zone ("2027-01-01T17:42"): it is the workspace's time.
        if (targetType == java.time.Instant.class && value instanceof String textValue) {
            return localInstant(textValue.strip());
        }
        if (service.objectMapper != null) {
            try {
                return service.objectMapper.convertValue(value, targetType);
            } catch (JacksonException exception) {
                throw new IllegalArgumentException(exception.getMessage(), exception); // A bad value, not a server fault.
            }
        }
        return value;
    }

    /** An instant with a zone or offset as written; one without, in the workspace's time zone (System Settings → Regional). */
    private static java.time.Instant localInstant(String text) {
        try {
            return java.time.OffsetDateTime.parse(text).toInstant();
        } catch (java.time.format.DateTimeParseException noOffset) {
            try {
                return java.time.Instant.parse(text);
            } catch (java.time.format.DateTimeParseException noZone) {
                java.time.LocalDateTime local;
                try {
                    local = java.time.LocalDateTime.parse(text.replace(' ', 'T'));
                } catch (java.time.format.DateTimeParseException unreadable) {
                    throw new IllegalArgumentException("\"" + text + "\" is not a valid date and time.", unreadable);
                }
                java.time.ZoneId zone;
                try {
                    zone = com.baobab.core.Baobab.settings().regional().timeZone();
                } catch (RuntimeException notStarted) {
                    zone = java.time.ZoneOffset.UTC;
                }
                return local.atZone(zone).toInstant();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Object resolveIncomingTableFieldValue(BFieldDefinition field, Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> listValue)) {
            throw new BaobabValidationException(
                    "Table field [" + field.fieldname() + "] must receive a list payload");
        }
        if (field.options() == null || field.options().isBlank()) {
            return value;
        }

        BResourceDefinition childDefinition = service.resourceRegistry.getRequired(field.options());
        Class<? extends BaobabDocument> childDocumentClass = resolveChildDocumentClass(field.options());
        List<BaobabDocument> children = new ArrayList<>(listValue.size());
        for (Object entry : listValue) {
            if (entry == null) {
                continue;
            }
            if (entry instanceof BaobabDocument childDocument) {
                childDocument.setResourceType(field.options());
                children.add(childDocument);
                continue;
            }
            if (!(entry instanceof Map<?, ?> rawMap)) {
                throw new BaobabValidationException(
                        "Table field [" + field.fieldname() + "] received an unsupported row payload type");
            }
            BaobabDocument childDocument = instantiateDocument(childDocumentClass);
            childDocument.setResourceType(field.options());
            Map<String, Object> rowValues = new LinkedHashMap<>();
            rawMap.forEach((key, rowValue) -> rowValues.put(String.valueOf(key), rowValue));
            apply(childDefinition, childDocument, rowValues);
            children.add(childDocument);
        }
        return children;
    }

    private Object normalizeGenericFieldValue(BFieldDefinition field, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String textValue && textValue.isBlank()) {
            return switch (field.fieldtype()) {
                case DATA, SELECT, TEXT -> value;
                default -> null;
            };
        }
        if (field.fieldtype() == BFieldType.LINK) {
            return BaobabUuidUtils.parseUuid(value).map(uuid -> (Object) uuid).orElse(value);
        }
        if (field.fieldtype() == BFieldType.MULTISELECT) {
            List<String> values = com.baobab.core.utils.BaobabFieldValues.stringList(value);
            return values.isEmpty() ? null : values;
        }
        return value;
    }

    private Object resolveIncomingFieldValue(BFieldDefinition field, Object value) {
        if (!isManagedLinkField(field) || value == null) {
            return value;
        }
        if (value instanceof BaobabDocument linkedDocument) {
            return linkedDocument.getId();
        }
        if (value instanceof String textValue && textValue.isBlank()) {
            return null;
        }
        Optional<UUID> parsedId = BaobabUuidUtils.parseUuid(value);
        if (parsedId.isPresent()) {
            return parsedId.get();
        }

        String lookupKey = value.toString().trim();
        Optional<? extends BaobabDocument> linkedDocument = resolveLinkedDocument(field.options(), lookupKey);
        if (linkedDocument.isPresent() && linkedDocument.get().getId() != null) {
            return linkedDocument.get().getId();
        }
        throw new BaobabValidationException(
                "Could not resolve link field [" + field.fieldname() + "] for value [" + lookupKey + "]");
    }

    private Optional<? extends BaobabDocument> resolveLinkedDocument(String documentType, String lookupKey) {
        if (service.serviceRegistry != null) {
            Optional<DocumentService<? extends BaobabDocument>> targetService = service.serviceRegistry.getServiceByName(documentType);
            if (targetService.isPresent()) {
                Optional<? extends BaobabDocument> viaService = targetService.get().getDocument(documentType, lookupKey);
                if (viaService.isPresent()) {
                    return viaService;
                }
            }
        }
        BResourceDefinition definition = service.resourceRegistry.getRequired(documentType);
        Optional<BaobabDocument> document = service.baobabDB.getDocument(definition, lookupKey);
        if (document.isPresent()) {
            return document;
        }
        return BaobabUuidUtils.parseUuid(lookupKey)
                .flatMap(uuid -> service.baobabDB.getDocumentById(definition, uuid));
    }

    private Class<? extends BaobabDocument> resolveChildDocumentClass(String documentType) {
        if (service.serviceRegistry != null) {
            Optional<DocumentService<? extends BaobabDocument>> targetService = service.serviceRegistry.getServiceByName(documentType);
            if (targetService.isPresent() && targetService.get().getDocClass() != BaobabDocument.class) {
                return targetService.get().getDocClass();
            }
        }
        return GenericDocument.class;
    }

    private BaobabDocument instantiateDocument(Class<? extends BaobabDocument> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new BaobabConfigurationException(
                    "Failed to instantiate document class " + type.getSimpleName(),
                    exception);
        }
    }

    boolean isManagedLinkField(BFieldDefinition field) {
        return field.fieldtype() == BFieldType.LINK
                && field.options() != null
                && !field.options().isBlank()
                && service.resourceRegistry.listAll().stream()
                        .anyMatch(definition -> definition.resourceName().equals(field.options()));
    }

    private boolean isBaseDocumentField(String fieldname) {
        return switch (fieldname) {
            case BaobabConstants.FIELD_ID,
                    BaobabConstants.FIELD_NAME,
                    BaobabConstants.FIELD_TENANT_ID,
                    BaobabConstants.FIELD_OWNER,
                    BaobabConstants.FIELD_CREATED_AT,
                    BaobabConstants.FIELD_MODIFIED_AT,
                    BaobabConstants.FIELD_CREATED_BY,
                    BaobabConstants.FIELD_MODIFIED_BY,
                    BaobabConstants.FIELD_DOCSTATUS,
                    BaobabConstants.FIELD_VERSION -> true;
            default -> false;
        };
    }

    private void setSystemField(BaobabDocument document, String fieldname, Object value) {
        switch (fieldname) {
            case BaobabConstants.FIELD_ID -> document.setId(BaobabUuidUtils.parseUuid(value).orElse(null));
            case BaobabConstants.FIELD_NAME -> document.setName(value == null ? null : value.toString());
            case BaobabConstants.FIELD_TENANT_ID -> document.setTenantId(value == null ? null : value.toString());
            case BaobabConstants.FIELD_OWNER -> document.setOwner(value == null ? null : value.toString());
            case BaobabConstants.FIELD_CREATED_AT -> document.setCreatedAt(convertSystemInstant(value));
            case BaobabConstants.FIELD_MODIFIED_AT -> document.setModifiedAt(convertSystemInstant(value));
            case BaobabConstants.FIELD_CREATED_BY -> document.setCreatedBy(value == null ? null : value.toString());
            case BaobabConstants.FIELD_MODIFIED_BY -> document.setModifiedBy(value == null ? null : value.toString());
            case BaobabConstants.FIELD_DOCSTATUS -> document.setDocstatus((Integer) convertIncomingValue(value, Integer.class));
            case BaobabConstants.FIELD_VERSION -> document.setVersion((Long) convertIncomingValue(value, Long.class));
            default -> {
            }
        }
    }

    private Instant convertSystemInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String textValue && !textValue.isBlank()) {
            return Instant.parse(textValue);
        }
        return (Instant) convertIncomingValue(value, Instant.class);
    }

    BaobabDocument coerce(
            String documentType,
            BaobabDocument source,
            Class<? extends BaobabDocument> targetType) {
        if (targetType.isInstance(source)) {
            source.setResourceType(documentType);
            return source;
        }
        try {
            var constructor = targetType.getDeclaredConstructor();
            constructor.setAccessible(true);
            BaobabDocument target = constructor.newInstance();
            target.setResourceType(documentType);
            target.setId(source.getId());
            target.setName(source.getName());
            target.setTenantId(source.getTenantId());
            target.setOwner(source.getOwner());
            target.setCreatedBy(source.getCreatedBy());
            target.setCreatedAt(source.getCreatedAt());
            target.setModifiedBy(source.getModifiedBy());
            target.setModifiedAt(source.getModifiedAt());
            target.setVersion(source.getVersion());
            target.setDocstatus(source.getDocstatus());
            target.setLeftEmpty(source.getLeftEmpty());
            apply(service.resourceRegistry.getRequired(documentType), target, source.getData());
            source.getPendingRelatedDocuments().forEach(related -> target.queueRelatedDocument(
                    related.resourceName(),
                    related.document(),
                    related.parentDocumentTypeField(),
                    related.parentIdField()));
            return target;
        } catch (ReflectiveOperationException exception) {
            throw new BaobabConfigurationException(
                    "Failed to instantiate typed document class " + targetType.getSimpleName(),
                    exception);
        }
    }

    @SuppressWarnings("unchecked")
    Object serialize(String relatedResourceType, Object value) {
        if (value instanceof BaobabDocument nestedDocument) {
            String nestedType = relatedResourceType != null && !relatedResourceType.isBlank()
                    ? relatedResourceType
                    : nestedDocument.getResourceType() != null && !nestedDocument.getResourceType().isBlank()
                            ? nestedDocument.getResourceType()
                            : nestedDocument.getClass().getSimpleName();
            return ((DocumentService<BaobabDocument>) service).toDocumentMap(nestedType, nestedDocument);
        }
        if (value instanceof List<?> list) {
            List<Object> serialized = new ArrayList<>(list.size());
            for (Object entry : list) {
                serialized.add(serialize(relatedResourceType, entry));
            }
            return serialized;
        }
        return value;
    }

    Object read(BaobabDocument document, BFieldDefinition field) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String property = toCamelCase(field.fieldname());
        if (wrapper.isReadableProperty(property)) return wrapper.getPropertyValue(property);
        return document.getData().get(field.fieldname());
    }

    void write(BaobabDocument document, BFieldDefinition field, String value) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String property = toCamelCase(field.fieldname());
        if (wrapper.isWritableProperty(property)) {
            wrapper.setPropertyValue(property, value);
            if (field.storage() == FieldStorage.PHYSICAL) return;
        }
        document.getData().put(field.fieldname(), value);
    }

    /**
     * Refuses a Select or MultiSelect value the field does not offer, also in table rows. A field without options
     * takes any value, and so does one whose options the type's form script sets: those choices are only known to the
     * open form, which checks them. A value the record already holds stays allowed,
     * so taking an option away does not block every later change to older records.
     */
    void requireOfferedChoices(BResourceDefinition definition, BaobabDocument doc, Supplier<Optional<? extends BaobabDocument>> stored) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.TABLE && field.options() != null) {
                BResourceDefinition child = service.resourceRegistry.find(field.options()).orElse(null);
                if (child == null || !(read(doc, field) instanceof List<?> rows)) continue;
                for (BFieldDefinition column : child.fields()) {
                    List<String> refused = notOffered(column, rows.stream().map(row -> cell(row, column)).toList());
                    if (refused.isEmpty() || scriptSetsOptions(definition, column)) continue;
                    Object before = stored.get().map(old -> read(old, field)).orElse(null);
                    List<?> oldRows = before instanceof List<?> list ? list : List.of();
                    refuse(field.label() + ": " + column.label(), column, refused,
                            notOffered(column, oldRows.stream().map(row -> cell(row, column)).toList()));
                }
                continue;
            }
            List<String> refused = notOffered(field, java.util.Collections.singletonList(read(doc, field)));
            if (refused.isEmpty() || scriptSetsOptions(definition, field)) continue;
            refuse(field.label(), field, refused,
                    notOffered(field, java.util.Collections.singletonList(stored.get().map(old -> read(old, field)).orElse(null))));
        }
    }

    /**
     * Refuses a Link to a record its field does not allow, such as a record that is not a group where only groups may
     * be chosen ({@code link_filters}). One read per limited Link whose value changed; unchanged values are not checked,
     * so tightening a limit does not block later edits to older records.
     */
    void requireLinkChoices(BResourceDefinition definition, BaobabDocument doc, Supplier<Optional<? extends BaobabDocument>> stored) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.linkFilters() == null || !isManagedLinkField(field)) continue;
            Optional<UUID> chosen = BaobabUuidUtils.parseUuid(read(doc, field));
            if (chosen.isEmpty()) continue;
            Object before = stored.get().map(old -> read(old, field)).orElse(null);
            if (chosen.equals(BaobabUuidUtils.parseUuid(before))) continue;
            BResourceDefinition target = service.resourceRegistry.getRequired(field.options());
            List<com.baobab.core.persistence.FilterCriterion> filters = new ArrayList<>(List.of(new com.baobab.core.persistence.FilterCriterion(
                    BaobabConstants.FIELD_ID, com.baobab.core.persistence.SqlFilterOperator.EQ, chosen.get())));
            List<String> rules = new ArrayList<>();
            field.linkFilters().forEach((name, value) -> {
                BFieldDefinition limited = target.fields().stream().filter(candidate -> candidate.fieldname().equals(name)).findFirst()
                        .orElseThrow(() -> new BaobabValidationException(field.label() + " is limited by " + name
                                + ", which " + target.resourceLabel() + " does not have."));
                filters.add(new com.baobab.core.persistence.FilterCriterion(name, com.baobab.core.persistence.SqlFilterOperator.EQ,
                        limited.fieldtype() == BFieldType.BOOLEAN ? com.baobab.core.utils.BaobabFieldValues.isTruthy(value) : value));
                rules.add(limited.fieldtype() == BFieldType.BOOLEAN
                        ? limited.label() + (com.baobab.core.utils.BaobabFieldValues.isTruthy(value) ? " is ticked" : " is not ticked")
                        : limited.label() + " is " + value);
            });
            if (service.baobabDB.countMatching(target, filters, 1) == 0) {
                throw new BaobabValidationException(field.label() + ": only " + target.resourceLabel() + " records where "
                        + String.join(" and ", rules) + " can be chosen.");
            }
        }
    }

    /**
     * Refuses a save that leaves a required field empty, also in table rows. A field the stored record already had
     * empty stays allowed, so making a field required does not block later changes to older records. A field the type's
     * form script hides or makes optional is left to the form, which alone knows when.
     */
    void requireFilled(BResourceDefinition definition, BaobabDocument doc, Supplier<Optional<? extends BaobabDocument>> stored) {
        List<String> missing = new ArrayList<>();
        for (BFieldDefinition field : definition.fields()) {
            Object value = read(doc, field);
            if (field.required() && isEmpty(field, value) && !scriptDecides(definition, field)
                    && !stored.get().map(old -> isEmpty(field, read(old, field))).orElse(false)) {
                missing.add(field.label());
            }
            if (field.fieldtype() != BFieldType.TABLE || field.options() == null || !(value instanceof List<?> rows)) continue;
            BResourceDefinition child = service.resourceRegistry.find(field.options()).orElse(null);
            if (child == null) continue;
            for (BFieldDefinition column : child.fields()) {
                if (!column.required()) continue;
                List<?> empty = rows.stream().filter(row -> isEmpty(column, cell(row, column))).toList();
                if (empty.isEmpty() || scriptDecides(definition, column) || scriptDecides(definition, field)) continue;
                java.util.Set<String> emptyBefore = stored.get().map(old -> read(old, field) instanceof List<?> list ? list : List.of())
                        .orElse(List.of()).stream().filter(row -> isEmpty(column, cell(row, column))).map(this::rowId)
                        .collect(java.util.stream.Collectors.toSet());
                if (empty.stream().map(this::rowId).anyMatch(id -> id.isEmpty() || !emptyBefore.contains(id))) {
                    missing.add(field.label() + ": " + column.label());
                }
            }
        }
        if (!missing.isEmpty()) {
            throw new BaobabValidationException(missing.size() == 1 ? missing.get(0) + " is required."
                    : "These are required: " + String.join(", ", missing) + ".");
        }
    }

    /** An unset checkbox means no, so it is never empty. */
    private static boolean isEmpty(BFieldDefinition field, Object value) {
        return field.fieldtype() != BFieldType.BOOLEAN && (value == null || value instanceof String text && text.isBlank()
                || value instanceof java.util.Collection<?> values && values.isEmpty());
    }

    private String rowId(Object row) {
        Object id = row instanceof BaobabDocument document ? document.getId() : row instanceof Map<?, ?> map ? map.get("id") : null;
        return id == null ? "" : id.toString();
    }

    private boolean scriptDecides(BResourceDefinition definition, BFieldDefinition field) {
        return scriptMentions(definition, field, DECIDES_REQUIRED);
    }

    private boolean scriptSetsOptions(BResourceDefinition definition, BFieldDefinition field) {
        return scriptMentions(definition, field, SETS_OPTIONS);
    }

    /** Asked only once a value is about to be refused, so an ordinary save does not read the script. */
    private boolean scriptMentions(BResourceDefinition definition, BFieldDefinition field, Pattern call) {
        BResourceDefinition scripts = service.resourceRegistry.find(BaobabConstants.Resources.CLIENT_SCRIPT).orElse(null);
        if (scripts == null) return false;
        return service.baobabDB.getList(scripts, List.of(new FilterCriterion(BaobabConstants.ClientScriptFields.DOCUMENT_TYPE,
                        SqlFilterOperator.EQ, definition.resourceName())), 1, 0).stream()
                .filter(script -> Boolean.TRUE.equals(script.fieldValue(BaobabConstants.ClientScriptFields.ENABLED)))
                .map(script -> String.valueOf(script.fieldValue(BaobabConstants.ClientScriptFields.SCRIPT)))
                .anyMatch(text -> call.matcher(text).find()
                        && Pattern.compile("['\"`]" + Pattern.quote(field.fieldname()) + "['\"`]").matcher(text).find());
    }

    private List<String> notOffered(BFieldDefinition field, List<?> given) {
        boolean several = field.fieldtype() == BFieldType.MULTISELECT;
        if (!several && field.fieldtype() != BFieldType.SELECT) return List.of();
        List<String> offered = BaobabFieldValues.optionValues(field.options());
        if (offered.isEmpty()) return List.of();
        return given.stream().filter(java.util.Objects::nonNull)
                .flatMap(value -> several ? BaobabFieldValues.stringList(value).stream() : java.util.stream.Stream.of(value.toString()))
                .filter(value -> !value.isBlank() && !offered.contains(value)).distinct().toList();
    }

    private void refuse(String label, BFieldDefinition field, List<String> refused, List<String> alreadyStored) {
        refused.stream().filter(value -> !alreadyStored.contains(value)).findFirst().ifPresent(value -> {
            throw new BaobabValidationException(label + " cannot be \"" + value + "\". Choose one of: "
                    + String.join(", ", BaobabFieldValues.optionValues(field.options())) + ".");
        });
    }

    private Object cell(Object row, BFieldDefinition column) {
        return row instanceof BaobabDocument document ? read(document, column)
                : row instanceof Map<?, ?> map ? map.get(column.fieldname()) : null;
    }

    void sealSecrets(BResourceDefinition definition, String documentType, BaobabDocument doc) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.SECRET) {
                Object value = read(doc, field);
                if (value instanceof String text && !text.isEmpty() && !com.baobab.core.security.BaobabSecrets.isSealed(text)) {
                    write(doc, field, requireSecrets().seal(text, doc.getTenantId(), documentType, doc.getId(), field.fieldname()));
                } else if (value != null && !(value instanceof String)) {
                    throw new BaobabValidationException(field.label() + " must be text.");
                }
            } else if (field.fieldtype() == BFieldType.TABLE && field.options() != null) {
                BResourceDefinition child = service.resourceRegistry.find(field.options()).orElse(null);
                if (child == null || child.fields().stream().noneMatch(column -> column.fieldtype() == BFieldType.SECRET)) continue;
                Object rows = read(doc, field);
                if (!(rows instanceof List<?> list)) continue;
                for (Object row : list) {
                    for (BFieldDefinition column : child.fields()) {
                        if (column.fieldtype() != BFieldType.SECRET) continue;
                        Object value = row instanceof BaobabDocument rowDocument ? read(rowDocument, column)
                                : row instanceof Map<?, ?> map ? map.get(column.fieldname()) : null;
                        if (!(value instanceof String text) || text.isEmpty() || com.baobab.core.security.BaobabSecrets.isSealed(text)) continue;
                        String sealed = requireSecrets().seal(text, doc.getTenantId(), documentType, doc.getId(), field.fieldname() + "." + column.fieldname());
                        if (row instanceof BaobabDocument rowDocument) write(rowDocument, column, sealed);
                        else if (row instanceof Map<?, ?> map) ((Map<String, Object>) map).put(column.fieldname(), sealed);
                    }
                }
            }
        }
    }

    private com.baobab.core.security.BaobabSecrets requireSecrets() {
        if (service.secrets == null) throw new BaobabConfigurationException("Secret fields are not available in this server.");
        return service.secrets;
    }
}
