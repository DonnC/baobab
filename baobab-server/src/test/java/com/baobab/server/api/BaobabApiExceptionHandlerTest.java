package com.baobab.server.api;

import com.baobab.core.automation.AutomationValidationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.utils.BaobabConstants;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpMethod;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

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
        var response=advice.handleAutomationException(new AutomationValidationException("INVALID_CREDENTIAL_REFERENCE","Use an approved reference"),request);
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().getProperties().get("reason")).isEqualTo("INVALID_CREDENTIAL_REFERENCE");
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
        assertThat(response.getBody().getProperties().get("code")).isEqualTo("BB-30");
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
        assertThat(response.getBody().getProperties().get("code")).isEqualTo("BB-31");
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
                        && "BB-91".equals(command.errorCode())
                        && "/api/document/Task/T-1".equals(command.requestPath())));
    }

    @Test
    void shouldRenderStandardizedHttpNotFoundResponse() {
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/h2-console"));

        ResponseEntity<Object> response = assertDoesNotThrow(() -> handler.handleException(
                new NoResourceFoundException(HttpMethod.GET, "/h2-console", "h2-console"), request));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(((ProblemDetail) response.getBody()).getProperties()).containsEntry("code", "BB-31");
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
                        && "BB-90".equals(command.errorCode())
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
        MDC.put(BaobabConstants.Logging.MDC_REQUEST_ID, "req-42");
        try {
            ResponseEntity<ProblemDetail> response = handler.handleUnexpected(
                    new org.springframework.jdbc.BadSqlGrammarException("insert", "INSERT INTO tabTask (user) VALUES (?)",
                            new SQLException("syntax error")),
                    new ServletWebRequest(servletRequest),
                    servletRequest);

            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getBody().getDetail())
                    .doesNotContain("INSERT", "tabTask", "SQL")
                    .contains("(BB-90, req-42)");
        } finally {
            MDC.clear();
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
        ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
        var conversion = new IllegalArgumentException(org.assertj.core.api.Assertions.catchThrowable(
                () -> mapper.convertValue(Map.of("issueDate", "Pending"), DatedRecord.class)));

        ResponseEntity<ProblemDetail> response = handler.handleBadRequest(conversion,
                new ServletWebRequest(new MockHttpServletRequest("POST", "/api/document/StockIssue")));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().getDetail()).isEqualTo("\"Pending\" is not a valid date for Issue date.");
    }

    @Test
    void shouldExplainBrokenDataRulesPlainly() {
        ResponseEntity<ProblemDetail> response = handler.handleDataIntegrity(
                new DuplicateKeyException("PreparedStatementCallback; duplicate key value violates unique constraint \"ux_serial\""),
                new ServletWebRequest(new MockHttpServletRequest("POST", "/api/document/Serial")));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().getDetail()).isEqualTo("Another record already has this value.");
    }

    static class DatedRecord {
        public LocalDate issueDate;
    }
}
