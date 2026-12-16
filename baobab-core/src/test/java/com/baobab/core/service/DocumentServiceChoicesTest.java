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
