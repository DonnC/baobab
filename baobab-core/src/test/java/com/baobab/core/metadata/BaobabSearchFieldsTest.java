package com.baobab.core.metadata;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabSearchFieldsTest {

    private static BFieldDefinition data(String name, boolean inList) {
        return new BFieldDefinition(name, name, name, BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, inList, null, false, null, false);
    }

    @Test
    void theNamingFieldIsSearchedNextToTheNameEvenAfterThreeListColumns() {
        BResourceDefinition project = new BResourceDefinition("Project", "Project", "p", "tabProject", true, "field:code",
                List.of(data("a", true), data("b", true), data("c", true), data("code", false)));
        assertThat(BaobabSearchFields.of(project)).containsExactly("name", "code", "a", "b");
    }

    @Test
    void aUsersEmailIsSearchedOnlyAsTheirName() {
        BResourceDefinition user = new BResourceDefinition("User", "User", "core", "tabUser", true, "field:email",
                List.of(data("email", true), data("phone", true)));
        assertThat(BaobabSearchFields.of(user)).containsExactly("name", "phone");
    }
}
