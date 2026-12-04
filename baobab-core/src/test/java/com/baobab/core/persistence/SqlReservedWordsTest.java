package com.baobab.core.persistence;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqlReservedWordsTest {

    @Test
    void recognisesReservedWordsInAnyCase() {
        assertThat(SqlReservedWords.isReserved("user")).isTrue();
        assertThat(SqlReservedWords.isReserved("ORDER")).isTrue();
        assertThat(SqlReservedWords.isReserved("status")).isFalse();
        assertThat(SqlReservedWords.isReserved(null)).isFalse();
    }

    @Test
    void refusesAColumnNamedWithAReservedWord() {
        assertThatThrownBy(() -> SqlReservedWords.requireUsableColumns(document(FieldStorage.PHYSICAL)))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("'user' is reserved");
    }

    @Test
    void allowsTheWordForAFieldKeptInAdditionalData() {
        assertThatCode(() -> SqlReservedWords.requireUsableColumns(document(FieldStorage.JSONB)))
                .doesNotThrowAnyException();
    }

    private static BResourceDefinition document(FieldStorage storage) {
        return new BResourceDefinition("BranchUser", "Branch User", "stock", "tabBranchUser", true, "UUID",
                List.of(new BFieldDefinition("branch-user", "user", "User", BFieldType.LINK, storage,
                        true, null, true, true)));
    }
}
