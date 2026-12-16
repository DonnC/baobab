package com.baobab.server.api;

import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.BaobabReference;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Baobab's error body: Spring's {@link ProblemDetail} with a {@code code} clients can act on, a {@code reference} to
 * search for and the time. */
public final class BaobabProblem {

    private BaobabProblem() {
    }

    public static ProblemDetail of(HttpStatus status, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        return identify(problem, code);
    }

    public static ResponseEntity<ProblemDetail> response(HttpStatus status, String detail, String code) {
        return ResponseEntity.status(status).body(of(status, detail, code));
    }

    static ProblemDetail identify(ProblemDetail problem, String code) {
        if (problem.getInstance() == null
                && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current) {
            problem.setInstance(URI.create(current.getRequest().getRequestURI()));
        }
        problem.setProperty("code", code);
        AuditExecutionContext.current().ifPresent(state -> state.errorCode = code);
        BaobabReference.current().ifPresent(reference -> problem.setProperty("reference", reference));
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    public static String httpCode(int status) {
        return "ERR-HTTP-" + status;
    }

    /** Writes the same body from a filter, where Spring MVC does not answer. */
    public static void write(ObjectMapper mapper, HttpServletRequest request, HttpServletResponse response,
            HttpStatus status, String detail, String code) throws IOException {
        ProblemDetail problem = of(status, detail, code);
        problem.setInstance(URI.create(request.getRequestURI()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", problem.getTitle());
        body.put("status", problem.getStatus());
        body.put("detail", problem.getDetail());
        body.put("instance", problem.getInstance());
        body.putAll(problem.getProperties());
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8);
        mapper.writeValue(response.getWriter(), body);
    }
}
