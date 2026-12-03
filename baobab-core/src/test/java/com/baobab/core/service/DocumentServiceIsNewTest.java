package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentServiceIsNewTest {

    private final BaobabDB db = mock(BaobabDB.class);
    private final BResourceRegistry registry = mock(BResourceRegistry.class);
    private final NoteService service = new NoteService(db, registry);

    @BeforeEach
    void setUp() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of(), false));
        when(registry.getRequired("Note")).thenReturn(new BResourceDefinition("Note", "Note", "notes", "tabNote",
                true, "UUID", List.of(new BFieldDefinition("note-text", "text", "Text", BFieldType.DATA,
                        FieldStorage.PHYSICAL, false, null, false, true))));
        when(db.save(any(BResourceDefinition.class), any(BaobabDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void aDocumentWithoutIdentityIsNewInEveryStage() {
        service.save(new Note());

        assertThat(service.seen).containsExactly("beforeValidate=true", "validate=true", "beforeSave=true",
                "afterSave=true");
    }

    @Test
    void aStoredDocumentIsNotNew() {
        Note stored = new Note();
        stored.setName("NOTE-1");
        when(db.get(eq(Note.class), eq("NOTE-1"))).thenReturn(stored);
        Note incoming = new Note();
        incoming.setName("NOTE-1");

        service.save(incoming);

        assertThat(service.seen).containsExactly("beforeValidate=false", "validate=false", "beforeSave=false",
                "afterSave=false");
    }

    @Test
    void aNamedDocumentNotYetStoredIsNew() {
        Note incoming = new Note();
        incoming.setName("NOTE-2");

        service.save(incoming);

        assertThat(service.seen).first().isEqualTo("beforeValidate=true");
    }

    static final class Note extends BaobabDocument {
    }

    static final class NoteService extends DocumentService<Note> {
        final List<String> seen = new ArrayList<>();

        NoteService(BaobabDB db, BResourceRegistry registry) {
            super(db, registry, Note.class);
        }

        @Override protected void beforeValidate(Note doc) { seen.add("beforeValidate=" + isNew(doc)); }
        @Override protected void validate(Note doc) { seen.add("validate=" + isNew(doc)); }
        @Override protected void beforeSave(Note doc) { seen.add("beforeSave=" + isNew(doc)); }
        @Override protected void afterSave(Note doc) { seen.add("afterSave=" + isNew(doc)); }
    }
}
