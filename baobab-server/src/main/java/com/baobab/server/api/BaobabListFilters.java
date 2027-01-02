package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BaobabSearchFields;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.FilterValues;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabFieldValues;
import java.util.Arrays;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a list request's filters and sort into checked criteria. Every field must be one of the document's
 * own, the current user must be able to see it, and every value must suit the field's type, so a bad request
 * gets a plain 400 rather than a database error, on PostgreSQL as on H2.
 *
 * <p>{@code filters} is a JSON array of {@code [field, operator, value]} triples. Operators: {@code =},
 * {@code !=}, {@code >}, {@code >=}, {@code <}, {@code <=}, {@code like} (ignores case; {@code %} matches
 * anything), {@code in} (a list of values), and {@code is} with {@code "set"} or {@code "not set"}.
 * {@code ["any of", [[...], [...]]]} holds when at least one of its conditions does.</p>
 *
 * <p>{@code @me} stands for the signed-in person in a link to User, and in owner, created_by and modified_by.
 * {@code @today}, {@code @today+7} and {@code @today-30} stand for a day in a date field.</p>
 */
@Component
public class BaobabListFilters {

    private static final Map<String, BFieldType> SYSTEM_FIELDS = Map.of(
            "id", BFieldType.LINK,
            "name", BFieldType.DATA,
            "owner", BFieldType.DATA,
            "created_by", BFieldType.DATA,
            "modified_by", BFieldType.DATA,
            "created_at", BFieldType.DATETIME,
            "modified_at", BFieldType.DATETIME,
            "docstatus", BFieldType.INT);

    private static final Set<BFieldType> TEXT_TYPES = Set.of(
            BFieldType.DATA, BFieldType.TEXT, BFieldType.SELECT, BFieldType.TEXTEDITOR);

    private static final Set<String> PERSON_FIELDS = Set.of("owner", "created_by", "modified_by");
    private static final int MAX_SEARCHED = 8;
    private static final Pattern DAY = Pattern.compile("@(?:today|T)([+-]\\d{1,4})?");

    private final BResourceRegistry registry;
    private final BaobabFieldPolicies fieldPolicies;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<DocumentService<BaobabDocument>> documents;

    private final ObjectProvider<BaobabRecordAccess> access;

    public BaobabListFilters(BResourceRegistry registry, BaobabFieldPolicies fieldPolicies, ObjectMapper objectMapper,
            ObjectProvider<DocumentService<BaobabDocument>> documents, ObjectProvider<BaobabRecordAccess> access) {
        this.documents = documents;
        this.access = access;
        this.registry = registry;
        this.fieldPolicies = fieldPolicies;
        this.objectMapper = objectMapper;
    }

    /** The criteria in {@code filtersJson}, which may be null or blank. */
    public List<FilterCriterion> parse(String documentType, String filtersJson) {
        if (filtersJson == null || filtersJson.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(filtersJson);
        } catch (JacksonException exception) {
            throw new BaobabValidationException("The filters are not valid JSON.");
        }
        if (!root.isArray()) {
            throw new BaobabValidationException("The filters must be a list of [field, operator, value].");
        }
        Fields fields = fields(documentType);
        List<FilterCriterion> criteria = new ArrayList<>();
        for (JsonNode triple : root) {
            if (triple.isArray() && triple.size() == 2 && ANY_OF.equals(triple.get(0).asString("")) && triple.get(1).isArray()) {
                criteria.add(anyOf(fields, triple.get(1)));
                continue;
            }
            criteria.add(one(fields, triple));
        }
        return criteria;
    }

    /** {@code ["any of", [[field, operator, value], ...]]}: holds when at least one of the conditions does. */
    static final String ANY_OF = "any of";
    /** At most this many conditions in one "any of", so a filter stays something people can read. */
    static final int MAX_ALTERNATIVES = 20;

    private FilterCriterion anyOf(Fields fields, JsonNode alternatives) {
        if (alternatives.isEmpty() || alternatives.size() > MAX_ALTERNATIVES) {
            throw new BaobabValidationException("\"any of\" takes 1 to " + MAX_ALTERNATIVES + " conditions.");
        }
        List<List<FilterCriterion>> groups = new ArrayList<>();
        for (JsonNode condition : alternatives) groups.add(List.of(one(fields, condition)));
        @SuppressWarnings("unchecked")
        List<FilterCriterion>[] array = groups.toArray(new List[0]);
        return FilterCriterion.anyOf(array);
    }

    private FilterCriterion one(Fields fields, JsonNode triple) {
        if (!triple.isArray() || triple.size() != 3 || !triple.get(0).isString() || !triple.get(1).isString()) {
            throw new BaobabValidationException("Each filter must be [field, operator, value], or [\"any of\", [conditions]].");
        }
        String fieldname = triple.get(0).asString("");
        return fieldname.contains(".") ? linked(fields, fieldname, triple.get(1).asString(""), triple.get(2))
                : criterion(fields, fieldname, triple.get(1).asString(""), triple.get(2));
    }

    /**
     * A filter on a field of a linked record, such as {@code ["project.status", "=", "Active"]}: one link, checked and
     * converted as that record's own field. The person must be able to read the linked type and the field.
     */
    @SuppressWarnings("unchecked")
    private FilterCriterion linked(Fields fields, String path, String operator, JsonNode value) {
        String[] parts = path.split("\\.");
        if (parts.length != 2) throw new BaobabValidationException("Filter \"" + path + "\" follows more than one link; filter on a field of the linked record itself.");
        BFieldDefinition link = fields.require(parts[0]);
        if (link.fieldtype() != BFieldType.LINK || link.options() == null || link.options().isBlank()) {
            throw new BaobabValidationException(link.label() + " is not a Link, so \"" + path + "\" can't be filtered.");
        }
        String type = link.options().trim();
        var records = access.getIfAvailable();
        // Only where the person sees every record of the linked type; otherwise the filter would tell them about
        // linked records they cannot open.
        if (records != null && (!records.canReach(type, BaobabRecordAccess.READ)
                || !records.conditions(type, BaobabRecordAccess.READ).isEmpty())) {
            throw new BaobabValidationException("You can't filter by \"" + path + "\": you may not read every " + type + ".");
        }
        FilterCriterion target = criterion(fields(type), parts[1], operator, value);
        return prefixed(target, parts[0] + ".");
    }

    @SuppressWarnings("unchecked")
    private static FilterCriterion prefixed(FilterCriterion criterion, String prefix) {
        if (criterion.operator() == SqlFilterOperator.ANY_OF) {
            List<List<FilterCriterion>> groups = ((List<List<FilterCriterion>>) criterion.value()).stream()
                    .map(group -> group.stream().map(inner -> prefixed(inner, prefix)).toList()).toList();
            return new FilterCriterion("*", SqlFilterOperator.ANY_OF, groups);
        }
        return new FilterCriterion(prefix + criterion.field(), criterion.operator(), criterion.value());
    }

    /**
     * Records where any of {@code fieldnames} (comma-separated) contains {@code text}, ignoring case, as one condition.
     * Without names: the record's name and the text fields its list shows.
     */
    public FilterCriterion search(String documentType, String text, String fieldnames) {
        Fields fields = fields(documentType);
        if (fieldnames == null || fieldnames.isBlank()) {
            return indexedSearch(fields, text);
        }
        List<String> names = Arrays.stream(fieldnames.split(",")).map(String::trim).distinct().toList();
        if (names.size() > MAX_SEARCHED) {
            throw new BaobabValidationException("Search at most " + MAX_SEARCHED + " fields.");
        }
        JsonNode pattern = objectMapper.valueToTree("%" + text.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        return new FilterCriterion("*", SqlFilterOperator.ANY_OF, names.stream()
                .map(name -> List.of(criterion(fields, name, "like", pattern))).toList());
    }

    /** A picker search shorter than this looks among the newest {@link #PICKER_RECENT} records only. */
    static final int TRIGRAM_LENGTH = 3;
    /** How many of the newest records a one- or two-letter picker search reads. */
    static final int PICKER_RECENT = 10_000;

    /**
     * Records whose name, title or listed text contains {@code text}, as a link picker searches: the naming field,
     * title-like text fields (Title, Subject, Full Name...), and the list's text fields, never a hidden one. One or two
     * letters are too short for the trigram indexes, so they search the newest {@value #PICKER_RECENT} records (a
     * bounded read); a third letter searches every record through the indexes.
     */
    public List<FilterCriterion> searchPicker(String documentType, String text) {
        FilterCriterion search = indexedSearch(fields(documentType), text);
        return text.strip().length() < TRIGRAM_LENGTH
                ? List.of(search, new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.RECENT, PICKER_RECENT))
                : List.of(search);
    }

    /**
     * The default search: "contains" on {@link com.baobab.core.metadata.BaobabSearchFields} (the columns with search
     * indexes) and, for list Select fields, an exact match on the options whose label or value contains the text.
     * Fields stored as JSON are left out (except name fields, which have an index on the value), so the database
     * never has to read every record; name them in
     * {@code search_in} to search them anyway. Hidden fields are never searched.
     */
    private FilterCriterion indexedSearch(Fields fields, String text) {
        // Several words each match on their own, in any searched field: "Ann Moyo" finds a first and a last name
        // kept in separate columns. Each word still uses the same indexes.
        List<String> words = Arrays.stream(text.trim().split("\\s+")).filter(word -> !word.isBlank()).distinct().limit(3).toList();
        if (words.size() > 1) {
            return new FilterCriterion("*", SqlFilterOperator.ANY_OF,
                    List.of(words.stream().map(word -> indexedWord(fields, word)).toList()));
        }
        return indexedWord(fields, text);
    }

    private FilterCriterion indexedWord(Fields fields, String text) {
        BResourceDefinition definition = fields.definition();
        JsonNode pattern = objectMapper.valueToTree("%" + text.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        List<List<FilterCriterion>> groups = new ArrayList<>();
        BaobabSearchFields.of(definition).stream().filter(name -> !fields.hidden().contains(name))
                .forEach(name -> groups.add(List.of(criterion(fields, name, "like", pattern))));
        for (BFieldDefinition select : BaobabSearchFields.selects(definition)) {
            if (fields.hidden().contains(select.fieldname())) continue;
            List<String> matching = BaobabFieldValues.optionValuesMatching(select.options(), text);
            if (!matching.isEmpty()) groups.add(List.of(new FilterCriterion(select.fieldname(), SqlFilterOperator.IN, matching)));
        }
        return new FilterCriterion("*", SqlFilterOperator.ANY_OF, groups);
    }

    /** {@code field = value}, as sent in a plain query parameter. */
    public FilterCriterion equalTo(String documentType, String fieldname, String value) {
        BFieldDefinition field = fields(documentType).require(fieldname);
        return new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, FilterValues.fromText(field, value, registry));
    }

    /** The order for {@code orderBy} and {@code direction} ({@code asc} or {@code desc}), or null for newest first. */
    public ListOrder order(String documentType, String orderBy, String direction) {
        if (orderBy == null || orderBy.isBlank()) {
            return null;
        }
        BFieldDefinition field = fields(documentType).require(orderBy);
        if (field.fieldtype() == BFieldType.TABLE) {
            throw new BaobabValidationException("A list cannot be sorted by the table " + field.label() + ".");
        }
        if (field.fieldtype() == BFieldType.SECRET) {
            throw new BaobabValidationException("A list cannot be sorted by the secret " + field.label() + ".");
        }
        String normalized = direction == null || direction.isBlank() ? "asc" : direction.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "asc" -> ListOrder.ascending(field.fieldname());
            case "desc" -> ListOrder.descending(field.fieldname());
            default -> throw new BaobabValidationException("Sort order must be asc or desc.");
        };
    }

    private FilterCriterion criterion(Fields fields, String fieldname, String operator, JsonNode value) {
        BFieldDefinition field = fields.require(fieldname);
        if (field.fieldtype() == BFieldType.TABLE) {
            throw new BaobabValidationException("A list cannot be filtered by the table " + field.label() + ".");
        }
        if (field.fieldtype() == BFieldType.SECRET) {
            throw new BaobabValidationException("A list cannot be filtered by the secret " + field.label() + ".");
        }
        String name = field.fieldname();
        // "under" is how queries and reports write it; lists say "descendant of". Both mean the same.
        String spelled = operator.trim().toLowerCase(Locale.ROOT).replaceFirst("^under( or self)?$", "descendant of$1");
        switch (spelled) {
            case "is" -> {
                String state = value.isString() ? value.asString("").trim().toLowerCase(Locale.ROOT) : "";
                return switch (state) {
                    case "set" -> new FilterCriterion(name, SqlFilterOperator.NE, null);
                    case "not set" -> new FilterCriterion(name, SqlFilterOperator.EQ, null);
                    default -> throw new BaobabValidationException("Use \"set\" or \"not set\" with is.");
                };
            }
            case "like" -> {
                if (!TEXT_TYPES.contains(field.fieldtype()) && field.storage() != FieldStorage.JSONB) {
                    throw new BaobabValidationException(field.label() + " is not text, so it cannot be searched with like.");
                }
                return new FilterCriterion(name, SqlFilterOperator.ILIKE, scalar(field, value));
            }
            case "descendant of", "descendant of or self" -> {
                boolean ownTree = fields.definition().isTree() && (name.equals(fields.definition().tree().parentField())
                        || BaobabConstants.FIELD_NAME.equals(name));
                boolean linkToTree = field.fieldtype() == BFieldType.LINK && field.storage() != FieldStorage.JSONB
                        && registry.find(field.options()).map(BResourceDefinition::isTree).orElse(false);
                if (!ownTree && !linkToTree) {
                    throw new BaobabValidationException("Use descendant of with a tree's name or parent field, or a Link to a tree.");
                }
                return new FilterCriterion(name, spelled.endsWith("self")
                        ? SqlFilterOperator.DESCENDANT_OF_OR_SELF : SqlFilterOperator.DESCENDANT_OF, scalarText(value, field));
            }
            case "empty or >", "empty or >=" -> {
                // Open-ended values, such as an end date that is empty or still ahead: "still current".
                if (value.isNull()) throw new BaobabValidationException("Give a value to compare " + field.label() + " with.");
                SqlFilterOperator after = spelled.endsWith(">=") ? SqlFilterOperator.GTE : SqlFilterOperator.GT;
                return FilterCriterion.anyOf(List.of(new FilterCriterion(name, SqlFilterOperator.EQ, null)),
                        List.of(new FilterCriterion(name, after, FilterValues.fromText(field, scalar(field, value), registry))));
            }
            case "in" -> {
                if (!value.isArray()) {
                    throw new BaobabValidationException("Use a list of values with in.");
                }
                List<Object> values = new ArrayList<>();
                value.forEach(item -> values.add(FilterValues.fromText(field, scalar(field, item), registry)));
                return new FilterCriterion(name, SqlFilterOperator.IN, values);
            }
            default -> {
                SqlFilterOperator comparison = comparison(operator);
                if (value.isNull()) {
                    throw new BaobabValidationException("Use is \"not set\" to find records where "
                            + field.label() + " is empty.");
                }
                return new FilterCriterion(name, comparison, FilterValues.fromText(field, scalar(field, value), registry));
            }
        }
    }

    private static SqlFilterOperator comparison(String operator) {
        return switch (operator.trim()) {
            case "=" -> SqlFilterOperator.EQ;
            case "!=" -> SqlFilterOperator.NE;
            case ">" -> SqlFilterOperator.GT;
            case ">=" -> SqlFilterOperator.GTE;
            case "<" -> SqlFilterOperator.LT;
            case "<=" -> SqlFilterOperator.LTE;
            default -> throw new BaobabValidationException("Unknown filter operator: " + operator
                    + ". Use =, !=, >, >=, <, <=, like, in, is (set or not set), empty or >, empty or >=, under (descendant of) or under or self.");
        };
    }

    private static String scalarText(JsonNode value, BFieldDefinition field) {
        if (value == null || !value.isValueNode() || value.isNull() || value.asString("").isBlank()) {
            throw new BaobabValidationException("Give the record to look under for " + field.label() + ".");
        }
        return value.asString("").trim();
    }

    private String scalar(BFieldDefinition field, JsonNode value) {
        if (value == null || !value.isValueNode() || value.isNull()) {
            throw new BaobabValidationException("Give a single value to filter " + field.label() + " by.");
        }
        return meaning(field, value.asString(""));
    }

    /** The person or day a word such as {@code @me} stands for, in the fields where it can mean one. */
    private String meaning(BFieldDefinition field, String value) {
        if ("@me".equals(value) && (PERSON_FIELDS.contains(field.fieldname()) && field.storage() == FieldStorage.SYSTEM)) {
            return TenantContext.requireCurrent().userId();
        }
        if ("@me".equals(value) && field.fieldtype() == BFieldType.LINK && BaobabConstants.Resources.USER.equals(field.options())) {
            return documents.getObject().getList(BaobabConstants.Resources.USER, List.of(new FilterCriterion("email",
                            SqlFilterOperator.EQ, TenantContext.requireCurrent().userId())), 1, 0).stream()
                    .map(user -> user.getId().toString()).findFirst()
                    .orElseThrow(() -> new BaobabValidationException("Only a signed-in user can filter by @me."));
        }
        Matcher day = field.fieldtype() == BFieldType.DATE || field.fieldtype() == BFieldType.DATETIME ? DAY.matcher(value) : null;
        if (day != null && day.matches()) {
            return Baobab.settings().today().plusDays(day.group(1) == null ? 0 : Long.parseLong(day.group(1))).toString();
        }
        return value;
    }

    private Fields fields(String documentType) {
        BResourceDefinition definition = registry.getRequired(documentType);
        return new Fields(definition, fieldPolicies.unreadableFields(definition));
    }

    private record Fields(BResourceDefinition definition, Set<String> hidden) {
        BFieldDefinition require(String fieldname) {
            String name = fieldname == null ? "" : fieldname.trim();
            BFieldDefinition field = null;
            BFieldType systemType = SYSTEM_FIELDS.get(name);
            if (systemType != null) {
                field = new BFieldDefinition("system-" + name, name, name, systemType, FieldStorage.SYSTEM,
                        true, null, true, true);
            } else {
                field = definition.fields().stream()
                        .filter(candidate -> candidate.fieldname().equals(name))
                        .findFirst()
                        .orElse(null);
            }
            if (field == null || hidden.contains(name)) {
                throw new BaobabValidationException(definition.resourceLabel() + " has no field " + name + " to filter or sort by.");
            }
            return field;
        }
    }
}
