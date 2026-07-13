package com.baobab.server.api;

import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.BaobabExceptionLogger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;

class BaobabApiExceptionHandlerTest {

    private BaobabExceptionLogger exceptionLogger;
    private BaobabApiExceptionHandler handler;

    @BeforeEach
    void setUp() {
        exceptionLogger = Mockito.mock(BaobabExceptionLogger.class);
        handler = new BaobabApiExceptionHandler(exceptionLogger);
    }

    @Test
    void shouldRenderStandardizedValidationResponse() {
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
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/api/core/document/Task/UNKNOWN"));

        ResponseEntity<BaobabErrorResponse> response = handler.handleBaobabException(
                new BaobabNotFoundException("Task", "UNKNOWN"),
                request);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("ERR-RES-003");
    }

    @Test
    void shouldRenderStandardizedHttpNotFoundResponse() {
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/h2-console"));

        ResponseEntity<BaobabErrorResponse> response = handler.handleNotFound(
                new NoResourceFoundException(HttpMethod.GET, "/h2-console"),
                request);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("ERR-HTTP-404");
    }

    @Test
    void shouldQueueUnexpectedExceptionsAsAsyncExceptionLogs() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("GET", "/api/document/Task");
        servletRequest.setQueryString("limit=20");
        ServletWebRequest request = new ServletWebRequest(servletRequest);

        ResponseEntity<BaobabErrorResponse> response = handler.handleUnexpected(
                new IllegalStateException("Boom"),
                request,
                servletRequest);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        verify(exceptionLogger).logAsync(argThat(command ->
                command != null
                        && "Unhandled API Exception".equals(command.title())
                        && "api".equals(command.source())
                        && "ERR-SYS-999".equals(command.errorCode())
                        && IllegalStateException.class.getName().equals(command.exceptionClass())
                        && "GET".equals(command.requestMethod())
                        && "/api/document/Task".equals(command.requestPath())
                        && "Boom".equals(command.message())
                        && command.stackTrace() != null
                        && command.requestDetails() != null
                        && command.snapshot() != null));
    }
}
