package com.baobab.core.utils;

import com.baobab.core.exception.BaobabException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class BaobabJsonUtilsTest {
    @Test void snapshotPolicyPreservesNullsAndPrecisionWithoutChangingTheConfiguredMapper() throws Exception {
        var mapper=tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().changeDefaultPropertyInclusion(i -> i.withValueInclusion(JsonInclude.Include.NON_NULL).withContentInclusion(JsonInclude.Include.NON_NULL)).build();
        var json=new BaobabJsonUtils(mapper);
        Map<String,Object> value=new LinkedHashMap<>();value.put("blank",null);value.put("amount",new BigDecimal("12345678901234567890.123456789"));
        String snapshot=json.writeSnapshot(value);
        Map<String,Object> restored=json.readSnapshot(snapshot,new TypeReference<>(){});
        assertThat(restored).containsKey("blank");assertThat(restored.get("amount")).isEqualTo(value.get("amount"));
        assertThat(mapper.writeValueAsString(value)).doesNotContain("blank");
    }
    @Test void byteBudgetAccountsForUtf8AndRejectsOversizedSerializedValues() {
        var json=new BaobabJsonUtils(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build());
        assertThat(json.writeBounded("é",4)).isEqualTo("\"é\"");
        assertThatThrownBy(()->json.writeBounded("é",3)).isInstanceOf(BaobabException.class);
        assertThatThrownBy(()->json.writeBounded(Map.of("value","x".repeat(1000000)),65536)).isInstanceOf(BaobabException.class);
    }
}
