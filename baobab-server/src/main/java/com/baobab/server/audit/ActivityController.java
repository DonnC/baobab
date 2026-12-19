package com.baobab.server.audit;

import com.baobab.core.audit.ActivityQuery;
import com.baobab.core.audit.ActivityStep;
import com.baobab.core.audit.ActivityTimeline;
import com.baobab.core.audit.BaobabActivity;
import com.baobab.core.utils.BaobabJsonUtils;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The timeline of a person or a record, as {@code Baobab.activity().timeline} gives it. */
@RestController
@RequestMapping("/api/activity")
public class ActivityController {
    private final BaobabActivity activity;

    public ActivityController(BaobabActivity activity) {
        this.activity = activity;
    }

    @GetMapping("/timeline")
    public ActivityTimeline timeline(@RequestParam(required = false) String person,
            @RequestParam(name = "document_type", required = false) String documentType,
            @RequestParam(name = "document_id", required = false) String documentId,
            @RequestParam(required = false) String session,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        return activity.timeline(new ActivityQuery(person, documentType, documentId, session, from, to));
    }

    /** The same steps as a file, one line each. Only the first {@value BaobabActivity#LIMIT}: narrow the range for more. */
    @GetMapping("/timeline.csv")
    public ResponseEntity<byte[]> file(@RequestParam(required = false) String person,
            @RequestParam(name = "document_type", required = false) String documentType,
            @RequestParam(name = "document_id", required = false) String documentId,
            @RequestParam(required = false) String session,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        ActivityTimeline timeline = timeline(person, documentType, documentId, session, from, to);
        String lines = timeline.steps().stream().map(ActivityController::line)
                .collect(Collectors.joining("\r\n", "time,session,person,action,label,outcome,document_type,document_name,document_id,"
                        + "changes,details,code,reference,ip\r\n", "\r\n"));
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("activity.csv").build().toString())
                .header("X-Truncated", Boolean.toString(timeline.more()))
                .body(("\uFEFF" + lines).getBytes(StandardCharsets.UTF_8));
    }

    private static String line(ActivityStep step) {
        String changes = step.changes().stream().map(change -> change.label() + ": " + shown(change.before()) + " -> " + shown(change.after()))
                .collect(Collectors.joining("; "));
        return Arrays.asList(step.at(), step.session(), step.actor(), step.action(), step.label(), step.outcome(), step.documentType(),
                        step.documentName(), step.documentId(), changes, step.details().isEmpty() ? "" : BaobabJsonUtils.toJson(step.details()),
                        step.code(), step.reference(), step.clientIp()).stream()
                .map(value -> cell(value == null ? "" : value.toString())).collect(Collectors.joining(","));
    }

    private static String shown(Object value) {
        return value == null || "".equals(value) ? "(empty)" : value instanceof String ? (String) value : BaobabJsonUtils.toJson(value);
    }

    /** Quoted, and never read as a formula by a spreadsheet. */
    private static String cell(String text) {
        boolean formula = !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0;
        return '"' + (formula ? "'" : "") + text.replace("\"", "\"\"") + '"';
    }
}
