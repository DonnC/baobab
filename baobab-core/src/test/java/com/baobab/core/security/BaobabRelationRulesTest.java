package com.baobab.core.security;

import com.baobab.core.exception.BaobabConfigurationException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabRelationRulesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static BaobabRelationRules.Parsed parse(String json) {
        return BaobabRelationRules.parse(JSON.readTree(json), "test/Invoice.relations.json");
    }

    @Test
    void readsRelationsAndTheirActionsByStage() {
        var parsed = parse("""
                {"document":"Invoice","relations":{"Reviewer":{"label":"Reviewer","can":["Comment"],"at":{"Review":["comment","endorse"],"final":[]}}}}""");
        RelationRule reviewer = parsed.relations().get("reviewer");
        assertThat(parsed.document()).isEqualTo("Invoice");
        assertThat(reviewer.actions(null, null)).containsExactly("comment");
        assertThat(reviewer.actions("Manager Approval", "review")).containsExactlyInAnyOrder("comment", "endorse");
        assertThat(reviewer.actions("Approved", "final")).isEmpty();
        assertThat(reviewer.mayEver("endorse")).isTrue();

        BaobabRelationRules rules = new BaobabRelationRules();
        rules.replace(Map.of("Invoice", parsed.relations()));
        assertThat(rules.declares("Invoice")).isTrue();
        assertThat(rules.grantingEver("Invoice", "endorse")).containsExactly("reviewer");
        assertThat(rules.rule("Invoice", " REVIEWER ")).isPresent();
    }

    @Test
    void refusesWhatOnlyRolesAndSharesMayGive() {
        assertThatThrownBy(() -> parse("""
                {"document":"Invoice","relations":{"reviewer":{"can":["write","delete"]},"bad name":{"can":["x"]}}}"""))
                .isInstanceOf(BaobabConfigurationException.class)
                .hasMessageContaining("write").hasMessageContaining("delete").hasMessageContaining("bad name");
    }
}
