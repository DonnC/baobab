package com.baobab.server.api;

import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.BaobabExceptionLogger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class BaobabApiExceptionHandlerTest {
    @Test void shouldRenderTypedAutomationFailuresOutsideAutomationControllers() {
        var logger=Mockito.mock(BaobabExceptionLogger.class);
        var advice=new BaobabApiExceptionHandler(logger, DataSize.ofMegabytes(1));
        var request=new ServletWebRequest(new MockHttpServletRequest("POST","/api/method/other-app"));
        var response=advice.handleAutomationException(new com.baobab.core.automation.AutomationValidationException("INVALID_CREDENTIAL_REFERENCE","Use an approved reference"),request);
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().getProperties().get("code")).isEqualTo("INVALID_CREDENTIAL_REFERENCE");
        verify(logger,never()).logAsync(any());
    }

    private BaobabExceptionLogger exceptionLogger;
    private BaobabApiExceptionHandler handler;

    @BeforeEach
    void setUp() {
        exceptionLogger = Mockito.mock(BaobabExceptionLogger.class);
        handler = new BaobabApiExceptionHandler(exceptionLogger, DataSize.ofMegabytes(1));
    }

    @Test
    void shouldRenderStandardizedValidationResponse() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("POST", "/api/core/document/Task");

        ResponseEntity<ProblemDetail> response = handler.handleBaobabException(
                new BaobabValidationException("Subject is required"),
                new ServletWebRequest(servletRequest),
                servletRequest);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties().get("code")).isEqualTo("ERR-VAL-001");
    }

    @Test
    void shouldRenderStandardizedNotFoundResponse() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("GET", "/api/core/document/Task/UNKNOWN");

        ResponseEntity<ProblemDetail> response = handler.handleBaobabException(
                new BaobabNotFoundException("Task", "UNKNOWN"),
                new ServletWebRequest(servletRequest),
                servletRequest);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties().get("code")).isEqualTo("ERR-RES-003");
        verify(exceptionLogger, never()).logAsync(any());
    }

    @Test
    void shouldLogFrameworkServerErrors() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("PUT", "/api/document/Task/T-1");

        ResponseEntity<ProblemDetail> response = handler.handleBaobabException(
                new BaobabPersistenceException("Failed to serialize additional_data", new IllegalStateException("cycle")),
                new ServletWebRequest(servletRequest),
                servletRequest);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        verify(exceptionLogger).logAsync(argThat(command ->
                command != null
                        && "api".equals(command.source())
                        && "ERR-DB-006".equals(command.errorCode())
                        && "/api/document/Task/T-1".equals(command.requestPath())));
    }

    @Test
    void shouldRenderStandardizedHttpNotFoundResponse() {
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/h2-console"));

        ResponseEntity<Object> response = assertDoesNotThrow(() -> handler.handleException(
                new NoResourceFoundException(HttpMethod.GET, "/h2-console", "h2-console"), request));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(((ProblemDetail) response.getBody()).getProperties()).containsEntry("code", "ERR-HTTP-404");
    }

    @Test
    void shouldQueueUnexpectedExceptionsAsAsyncExceptionLogs() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("GET", "/api/document/Task");
        servletRequest.setQueryString("limit=20");
        ServletWebRequest request = new ServletWebRequest(servletRequest);

        ResponseEntity<ProblemDetail> response = handler.handleUnexpected(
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

    @Test
    void shouldNeverEchoUnexpectedFailuresToUsers() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("POST", "/api/document/Task");
        org.slf4j.MDC.put(com.baobab.core.utils.BaobabConstants.Logging.MDC_REQUEST_ID, "req-42");
        try {
            ResponseEntity<ProblemDetail> response = handler.handleUnexpected(
                    new org.springframework.jdbc.BadSqlGrammarException("insert", "INSERT INTO tabTask (user) VALUES (?)",
                            new java.sql.SQLException("syntax error")),
                    new ServletWebRequest(servletRequest),
                    servletRequest);

            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getBody().getDetail())
                    .doesNotContain("INSERT", "tabTask", "SQL")
                    .contains("Reference: req-42");
        } finally {
            org.slf4j.MDC.clear();
        }
    }

    @Test
    void shouldHideDetailOfFrameworkServerErrors() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("PUT", "/api/document/Task/T-1");

        ResponseEntity<ProblemDetail> response = handler.handleBaobabException(
                new BaobabPersistenceException("PreparedStatementCallback; SQL [UPDATE tabTask SET ...]", new IllegalStateException("x")),
                new ServletWebRequest(servletRequest),
                servletRequest);

        assertThat(response.getBody().getDetail()).doesNotContain("PreparedStatement", "tabTask");
    }

    @Test
    void shouldExplainAValueOfTheWrongTypeByField() {
        tools.jackson.databind.ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        var conversion = new IllegalArgumentException(org.assertj.core.api.Assertions.catchThrowable(
                () -> mapper.convertValue(java.util.Map.of("issueDate", "Pending"), DatedRecord.class)));

        ResponseEntity<ProblemDetail> response = handler.handleBadRequest(conversion,
                new ServletWebRequest(new MockHttpServletRequest("POST", "/api/document/StockIssue")));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().getDetail()).isEqualTo("\"Pending\" is not a valid date for Issue date.");
    }

    @Test
    void shouldExplainBrokenDataRulesPlainly() {
        ResponseEntity<ProblemDetail> response = handler.handleDataIntegrity(
                new org.springframework.dao.DuplicateKeyException("PreparedStatementCallback; duplicate key value violates unique constraint \"ux_serial\""),
                new ServletWebRequest(new MockHttpServletRequest("POST", "/api/document/Serial")));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().getDetail()).isEqualTo("Another record already has this value.");
    }

    static class DatedRecord {
        public java.time.LocalDate issueDate;
    }
}
