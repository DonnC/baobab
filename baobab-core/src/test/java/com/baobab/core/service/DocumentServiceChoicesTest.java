package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentServiceChoicesTest {

    private final BResourceRegistry registry = mock(BResourceRegistry.class);
    private final com.baobab.core.persistence.BaobabDB db = mock(com.baobab.core.persistence.BaobabDB.class);
    private final DocumentValues values = new DocumentValues(
            new DocumentService<GenericDocument>(db, registry, GenericDocument.class) { });
    private final BResourceDefinition part = type("Part", field("state", BFieldType.SELECT, "Todo\nDone"));
    private final BResourceDefinition job = type("Job", field("status", BFieldType.SELECT, "open | Open\ndone | Done"),
            field("tags", BFieldType.MULTISELECT, "red\nblue"), field("free", BFieldType.SELECT, null),
            field("parts", BFieldType.TABLE, "Part"));

    @Test
    void acceptsOfferedEmptyAndUndeclaredChoices() {
        assertThatCode(() -> check(Map.of("status", "open", "tags", List.of("red", "blue"), "free", "anything"), null))
                .doesNotThrowAnyException();
        assertThatCode(() -> check(Map.of("status", ""), null)).doesNotThrowAnyException();
    }

    @Test
    void refusesValuesThatAreNotOffered() {
        assertThatThrownBy(() -> check(Map.of("status", "Open"), null)).isInstanceOf(BaobabValidationException.class)
                .hasMessage("status cannot be \"Open\". Choose one of: open, done.");
        assertThatThrownBy(() -> check(Map.of("tags", List.of("red", "green")), null)).hasMessageContaining("\"green\"");
    }

    @Test
    void refusesThemInTableRows() {
        when(registry.find("Part")).thenReturn(Optional.of(part));
        assertThatCode(() -> check(Map.of("parts", List.of(Map.of("state", "Done"))), null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(Map.of("parts", List.of(Map.of("state", "Todo"), Map.of("state", "Open"))), null))
                .hasMessage("parts: state cannot be \"Open\". Choose one of: Todo, Done.");
    }

    @Test
    void aRecordKeepsAValueWhoseOptionWasRemoved() {
        assertThatCode(() -> check(Map.of("status", "paused"), Map.of("status", "paused"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(Map.of("status", "paused"), Map.of("status", "open")))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void choicesSetByTheFormScriptAreLeftToTheForm() {
        script("frm.set_df_property('status', 'options', ['open', 'paused'].join('\\n'));", true);
        assertThatCode(() -> check(Map.of("status", "paused"), null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(Map.of("tags", List.of("green")), null)).isInstanceOf(BaobabValidationException.class);

        script("frm.set_df_property('status', 'read_only', 1);", true);
        assertThatThrownBy(() -> check(Map.of("status", "paused"), null)).isInstanceOf(BaobabValidationException.class);

        script("frm.set_df_property('status', 'options', 'paused');", false);
        assertThatThrownBy(() -> check(Map.of("status", "paused"), null)).isInstanceOf(BaobabValidationException.class);
    }

    private final BResourceDefinition line = type("Line", required("item", BFieldType.DATA), field("note", BFieldType.DATA, null));
    private final BResourceDefinition order = type("Order", required("buyer", BFieldType.DATA), required("tags", BFieldType.MULTISELECT),
            required("urgent", BFieldType.BOOLEAN), field("lines", BFieldType.TABLE, "Line"));

    @Test
    void refusesEmptyRequiredFields() {
        assertThatCode(() -> fill(Map.of("buyer", "Rudo", "tags", List.of("red")), null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> fill(Map.of("buyer", " ", "tags", List.of("red")), null))
                .isInstanceOf(BaobabValidationException.class).hasMessage("buyer is required.");
        assertThatThrownBy(() -> fill(Map.of("tags", List.of()), null)).hasMessage("These are required: buyer, tags.");
    }

    @Test
    void anOlderRecordKeepsWhatItNeverHadButCannotLoseAValue() {
        Map<String, Object> saved = Map.of("buyer", "Rudo");
        assertThatCode(() -> fill(Map.of("buyer", "Tendai"), saved)).doesNotThrowAnyException();
        assertThatThrownBy(() -> fill(Map.of("buyer", ""), saved)).hasMessage("buyer is required.");
    }

    @Test
    void refusesEmptyRequiredColumnsInNewRows() {
        when(registry.find("Line")).thenReturn(Optional.of(line));
        Map<String, Object> old = Map.of("id", "1", "note", "old");
        Map<String, Object> before = Map.of("buyer", "R", "tags", List.of("red"), "lines", List.of(old));
        assertThatCode(() -> fill(before, before)).doesNotThrowAnyException();
        assertThatThrownBy(() -> fill(Map.of("buyer", "R", "tags", List.of("red"), "lines", List.of(old, Map.of("note", "new"))), before))
                .hasMessage("lines: item is required.");
    }

    @Test
    void aFieldTheFormScriptMakesOptionalIsLeftToTheForm() {
        script("frm.set_df_property('buyer', 'hidden', frm.get_value('cash'));", true);
        assertThatCode(() -> fill(Map.of("tags", List.of("red")), null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> fill(Map.of("buyer", "R"), null)).hasMessage("tags is required.");
    }

    private void fill(Map<String, Object> data, Map<String, Object> stored) {
        values.requireFilled(order, document(data), () -> Optional.ofNullable(stored).map(this::document));
    }

    private static BFieldDefinition required(String name, BFieldType type) {
        return new BFieldDefinition(name, name, name, type, FieldStorage.JSONB, true, null, false, false, null, false, null);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void script(String text, boolean enabled) {
        BResourceDefinition scripts = type("ClientScript", field("script", BFieldType.TEXT, null));
        when(registry.find("ClientScript")).thenReturn(Optional.of(scripts));
        when(db.getList(org.mockito.ArgumentMatchers.eq(scripts), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(0)))
                .thenReturn((List) List.of(document(Map.of("script", text, "enabled", enabled))));
    }

    private void check(Map<String, Object> data, Map<String, Object> stored) {
        values.requireOfferedChoices(job, document(data), () -> Optional.ofNullable(stored).map(this::document));
    }

    private BaobabDocument document(Map<String, Object> data) {
        GenericDocument document = new GenericDocument();
        document.getData().putAll(data);
        return document;
    }

    private static BResourceDefinition type(String name, BFieldDefinition... fields) {
        return new BResourceDefinition(name, name, "jobs", "tab" + name, true, "UUID", List.of(fields));
    }

    private static BFieldDefinition field(String name, BFieldType type, String options) {
        return new BFieldDefinition(name, name, name, type, FieldStorage.JSONB, false, null, false, false, options, false, null);
    }
}
