package com.baobab.server.config;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class RequestPathTest {
    @Test void anEncodedOrPaddedSignInPathIsStillTheSignInPath() {
        for (String raw : List.of("/api/auth/%6Cogin", "/api//auth/login", "/api/auth/login;x=1", "/api/auth/%6c%6fgin")) {
            assertThat(BaobabRequestContextFilter.path(new MockHttpServletRequest("POST", raw))).as(raw).isEqualTo("/api/auth/login");
        }
    }
}
