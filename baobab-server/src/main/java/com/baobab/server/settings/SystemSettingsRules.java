package com.baobab.server.settings;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabTimeUtils;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Checks System Settings when they are saved, and makes the change apply at once on this server. Security and
 * upload settings can only be stricter than the server allows; a looser value is refused with the server's limit,
 * so nobody believes a setting applies when it does not.
 */
@Component
public class SystemSettingsRules {
    private static final int LONGEST_MESSAGE = 500;

    private final WorkspaceSettings settings;

    public SystemSettingsRules(WorkspaceSettings settings) {
        this.settings = settings;
    }

    @BaobabHook(resource = BaobabConstants.Resources.SYSTEM_SETTINGS, event = HookEvent.BEFORE_SAVE)
    public void check(HookContext context) {
        if (context.document() == null) return;
        Map<String, Object> values = context.document().getData();
        WorkspaceSettings.Limits limits = settings.limits();
        List<String> problems = new ArrayList<>();
        long idle = limits.idleTimeout().toMinutes();
        long hours = limits.sessionLifetime().toHours();
        long megabytes = limits.maxUploadBytes() / (1024 * 1024);
        atMost(problems, values, "idle_minutes", "Sign out after idle", idle, idle + " minutes");
        atMost(problems, values, "session_hours", "Longest session", hours, hours + " hours");
        atMost(problems, values, "sign_in_attempts", "Wrong passwords before a pause", limits.signInAttempts(),
                limits.signInAttempts() + " wrong passwords");
        atMost(problems, values, "max_upload_mb", "Largest upload", megabytes, megabytes + " MB");
        int length = WorkspaceSettings.number(values, "password_min_length");
        if (length != 0 && (length < limits.passwordMinLength() || length > 72))
            problems.add("Shortest password: between " + limits.passwordMinLength() + " and 72 characters; the server asks for at least "
                    + limits.passwordMinLength() + ".");
        int attempts = WorkspaceSettings.number(values, "sign_in_attempts");
        if (attempts != 0 && attempts < 3) problems.add("Wrong passwords before a pause: at least 3, so a typing slip does not lock people out.");
        for (String field : List.of("exception_log_days", "finished_job_days", "failed_job_days", "report_file_days", "read_notification_days")) {
            int days = WorkspaceSettings.number(values, field);
            if (days < 0 || days > 3650) problems.add(label(field) + ": between 1 and 3650 days, or empty for the server's setting.");
        }
        if (WorkspaceSettings.text(values, "announcement_message").length() > LONGEST_MESSAGE)
            problems.add("Message for everyone: at most " + LONGEST_MESSAGE + " characters.");
        if (WorkspaceSettings.text(values, "maintenance_message").length() > LONGEST_MESSAGE)
            problems.add("Maintenance message: at most " + LONGEST_MESSAGE + " characters.");
        Instant from = instant(values.get("announcement_from"));
        Instant until = instant(values.get("announcement_until"));
        if (from != null && until != null && !until.isAfter(from)) problems.add("Show until must be after Show from.");
        if (!problems.isEmpty()) throw new BaobabValidationException(String.join(" ", problems));
    }

    @BaobabHook(resource = BaobabConstants.Resources.SYSTEM_SETTINGS, event = HookEvent.AFTER_SAVE)
    public void saved(HookContext context) {
        settings.forget(TenantContext.requireTenantId());
    }

    private static void atMost(List<String> problems, Map<String, Object> values, String field, String label, long limit, String said) {
        int chosen = WorkspaceSettings.number(values, field);
        if (chosen < 0) problems.add(label + ": a positive number, or empty for the server's setting.");
        else if (chosen > limit) problems.add(label + ": the server allows at most " + said + ".");
    }

    private static String label(String field) {
        return switch (field) {
            case "exception_log_days" -> "Keep exception logs";
            case "finished_job_days" -> "Keep finished background jobs";
            case "failed_job_days" -> "Keep failed background jobs";
            case "report_file_days" -> "Keep report files";
            default -> "Keep read notifications";
        };
    }

    private static Instant instant(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try {
            return BaobabTimeUtils.toInstant(value);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }
}
