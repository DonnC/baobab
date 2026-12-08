package com.baobab.core.security;

import com.baobab.core.exception.BaobabAuthenticationException;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class BaobabProviderContractTest {
    @Test void existingLoginLambdasRemainValidAndOptionalOperationsFailExplicitly() {
        BaobabAuthenticationProvider provider = request -> null;
        assertThat(provider.capabilities()).containsExactly(BaobabAuthenticationProvider.Capability.LOGIN);
        assertThatThrownBy(() -> provider.register(new BaobabRegistrationRequest("default","user@example.org","secret","User",null,null,Map.of())))
                .isInstanceOfSatisfying(BaobabAuthenticationException.class, error -> {
                    assertThat(error.getReason()).isEqualTo(BaobabAuthenticationException.Reason.UNSUPPORTED_OPERATION);
                    assertThat(error.getStatusCode()).isEqualTo(501);
                });
        assertThatThrownBy(() -> provider.sync(new BaobabUserQuery("default",null), ignored -> {})).isInstanceOf(BaobabAuthenticationException.class);
    }
    @Test void credentialBearingRequestsNeverPrintSecrets() {
        assertThat(new BaobabRegistrationRequest("default","user@example.org","never-print","User",null,null,Map.of("token","private")).toString()).doesNotContain("never-print","private");
        assertThat(new BaobabVerificationRequest("default","user","login","sms","flow",Map.of("otp","123456")).toString()).doesNotContain("123456");
    }
}
