package com.baobab.rpa;

import com.baobab.core.automation.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ContractsTest {
    @Test void sdkHasNoBaobabOrSpringRuntimeDependency() {
        assertThrows(ClassNotFoundException.class,()->Class.forName("org.springframework.context.ApplicationContext"));
        assertThrows(ClassNotFoundException.class,()->Class.forName("com.baobab.core.document.BaobabDocument"));
    }
    @Test void expectedFailuresDeclareEffectCertainty() {
        assertEquals("none",new AutomationValidationException("INVALID_INPUT","Validate before an effect").result().effect());
        assertEquals("TRANSIENT",new AutomationTransientException("EOD is running").result().code());
        assertEquals("unknown",new AutomationException("TARGET_LOST","Check external evidence",AutomationException.Effect.UNKNOWN).result().effect());
    }
    @Test void contextsAreDetachedIncludingNestedValuesAndNulls() {
        var nested=new LinkedHashMap<String,Object>(); nested.put("account","A"); nested.put("optional",null);
        var source=new LinkedHashMap<String,Object>(); source.put("customer",nested);
        var a=new AutomationStepContext(source,Map.of(),Map.of(),"a:step",new Object(),()->{},v->{});
        nested.put("account","B");
        var b=new AutomationStepContext(source,Map.of(),Map.of(),"b:step",new Object(),()->{},v->{});
        assertEquals("A",((Map<?,?>)a.input().get("customer")).get("account"));
        assertEquals("B",((Map<?,?>)b.input().get("customer")).get("account"));
        assertNotSame(a.resource(),b.resource());
        assertThrows(UnsupportedOperationException.class,()->a.input().put("leak",true));
    }
    @Test void identityVersionHasOneSourceAndStatusReportsExplicitUrl() {
        var id=new WorkflowIdentity("customer-bot","0.2.0");
        assertEquals("customer-bot.lookup@0.2.0",id.step("lookup"));
        var status=RunStatus.from(Map.of("id","run","state","WAITING","node","review","revision",4,
            "outputs",Map.of("login",Map.of("url","https://example.test/secure"))));
        assertEquals("review",status.step()); assertEquals("https://example.test/secure",status.currentUrl());
        assertThrows(AutomationValidationException.class,()->new WorkflowIdentity("bot","${project.version}"));
    }
    @Test void unusedResourceBindingDoesNotChangeExistingDefinitionJsonPins() throws Exception {
        String json=new ObjectMapper().writeValueAsString(AutomationDefinition.Options.defaults());
        assertFalse(json.contains("resourceKeyInput"));
    }
}
