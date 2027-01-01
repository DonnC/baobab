package com.baobab.core.security;

import com.baobab.core.utils.BaobabJsonUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BaobabFieldHistoryTest {
    @SuppressWarnings("unchecked")
    private BaobabFieldPolicies policies(BaobabFieldPolicy... policies) {
        ObjectProvider<BaobabFieldPolicy> provider=mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(ignored->Arrays.stream(policies));
        return new BaobabFieldPolicies(provider);
    }
    @Test void staticPoliciesExposeOrdinaryDiffsWhileRemovingPrivateFields() {
        var filters=policies(new BaobabFieldPolicy() {
            @Override public boolean requiresFullRecord() { return false; }
            @Override public Set<String> hiddenFields(String type) { return "User".equals(type)?Set.of("provider_data"):Set.of(); }
        });
        Map<String,Object> changes=Map.of("client_auth_enabled",Map.of("old",false,"new",true),"provider_data",Map.of("new","private"));
        assertThat(filters.historicalChanges("User",changes)).containsOnlyKeys("client_auth_enabled");
        assertThat(filters.requiresFullRecord()).isFalse();
        assertThat(filters.historicalChanges("Project",Map.of("title",Map.of("new","Public")))).containsKey("title");
    }
    @Test void versionRecordsHideWhatTheirSourceTypeHides() {
        new BaobabJsonUtils(JsonMapper.builderWithJackson2Defaults().build());
        var filters=policies(new BaobabFieldPolicy() {
            @Override public boolean requiresFullRecord() { return false; }
            @Override public Set<String> hiddenFields(String type) { return "Employee".equals(type)?Set.of("salary"):Set.of(); }
        });
        String changes="{\"salary\":{\"old\":100,\"new\":200},\"title\":{\"old\":\"A\",\"new\":\"B\"}}";
        var version=new HashMap<String,Object>(Map.of("ref_type","Employee","changes",changes));
        assertThat((String)filters.beforeResponse("Version",version).get("changes")).contains("title").doesNotContain("salary","200");
        // Without a source type, or with changes that cannot be read, nothing can be checked.
        assertThat(filters.beforeResponse("Version",new HashMap<>(Map.of("changes",changes))).get("changes")).isEqualTo("{}");
        assertThat(filters.beforeResponse("Version",new HashMap<>(Map.of("ref_type","Employee","changes","salary=200"))).get("changes")).isEqualTo("{}");
        assertThat(policies().beforeResponse("Version",new HashMap<>(Map.of("changes",changes))).get("changes")).isEqualTo(changes);
    }
    @Test void unknownOrValueDependentPoliciesStillWithholdEveryHistoricalValue() {
        var filters=policies(new BaobabFieldPolicy() {});
        assertThat(filters.requiresFullRecord()).isTrue();
        assertThat(filters.historicalChanges("User",Map.of("email",Map.of("new","hidden@example.org")))).isEmpty();
    }
}
