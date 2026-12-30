package com.baobab.server.settings;

import com.baobab.core.settings.BaobabSettings;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What every signed-in person's screens need from System Settings: how to write dates and numbers, the announcement
 * showing now, whether changes are paused, and what may be uploaded. Security limits and retention stay on the server;
 * System Managers read and change the full settings through the System Settings document.
 */
@RestController
public class SystemSettingsController {
    private final WorkspaceSettings settings;

    public SystemSettingsController(WorkspaceSettings settings) {
        this.settings = settings;
    }

    @GetMapping("/api/system/settings")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> settings() {
        BaobabSettings current = settings.current();
        BaobabSettings.Regional regional = current.regional();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("regional", Map.of(
                "time_zone", regional.timeZone().getId(),
                "date_format", regional.dateFormat(),
                "date_pattern", regional.datePattern(),
                "time_pattern", regional.timePattern(),
                "first_day_of_week", regional.firstDayOfWeek().getValue(),
                "number_format", regional.numberFormat(),
                "currency", regional.currency(),
                "currency_precision", regional.currencyPrecision()));
        Map<String, Object> notice = new LinkedHashMap<>();
        current.notice().showingAt(Instant.now()).ifPresent(announcement -> {
            Map<String, Object> shown = new LinkedHashMap<>();
            shown.put("message", announcement.message());
            shown.put("level", announcement.level());
            shown.put("until", announcement.until() == null ? null : announcement.until().toString());
            notice.put("announcement", shown);
        });
        notice.put("maintenance", current.notice().maintenance());
        notice.put("maintenance_message", current.notice().maintenance() ? current.notice().maintenanceMessage() : "");
        view.put("notice", notice);
        view.put("files", Map.of(
                "max_upload_bytes", current.files().maxUploadBytes(),
                "blocked_types", List.copyOf(current.files().blockedTypes())));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
