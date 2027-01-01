package com.baobab.core.utils;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabFieldValuesTest {

    @BeforeAll
    static void mapper() {
        new BaobabJsonUtils(JsonMapper.builderWithJackson2Defaults().build());
    }

    @Test
    void readsListsFromCollectionsJsonAndText() {
        assertThat(BaobabFieldValues.stringList(List.of(" email", "sms", "email", ""))).containsExactly("email", "sms");
        assertThat(BaobabFieldValues.stringList("[\"system\",\"email\"]")).containsExactly("system", "email");
        assertThat(BaobabFieldValues.stringList("system, email\nsms")).containsExactly("system", "email", "sms");
        assertThat(BaobabFieldValues.stringList("[not json")).containsExactly("[not json");
        assertThat(BaobabFieldValues.stringList(null)).isEmpty();
    }

    @Test
    void readsOptionValuesWithOrWithoutLabels() {
        assertThat(BaobabFieldValues.optionValues("open\nin_review | In review\r\nclosed|Closed | done\n\nopen"))
                .containsExactly("open", "in_review", "closed");
        assertThat(BaobabFieldValues.optionValues(null)).isEmpty();
    }
}
