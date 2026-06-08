package com.baobab.server.api;

import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabApiExceptionHandlerTest {

    @Test
    void shouldRenderStandardizedValidationResponse() {
        BaobabApiExceptionHandler handler = new BaobabApiExceptionHandler();
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("POST", "/api/core/document/Task"));

        ResponseEntity<BaobabErrorResponse> response = handler.handleBaobabException(
                new BaobabValidationException("Subject is required"),
                request);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("ERR-VAL-001");
    }

    @Test
    void shouldRenderStandardizedNotFoundResponse() {
        BaobabApiExceptionHandler handler = new BaobabApiExceptionHandler();
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/api/core/document/Task/UNKNOWN"));

        ResponseEntity<BaobabErrorResponse> response = handler.handleBaobabException(
                new BaobabNotFoundException("Task", "UNKNOWN"),
                request);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("ERR-RES-003");
    }
}
