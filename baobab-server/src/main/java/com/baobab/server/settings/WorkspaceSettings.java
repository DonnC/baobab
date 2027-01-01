package com.baobab.server.settings;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.settings.BaobabSettings;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabTimeUtils;
import com.baobab.core.utils.CommittedEffects;
import com.baobab.server.auth.BaobabSessionProperties;
import com.baobab.server.config.BaobabExceptionLogProperties;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Currency;
import java.util.HashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Each workspace's System Settings, as the framework applies them. The server's own configuration is the limit:
 * security and upload settings can only be stricter than it, and empty fields mean the server's value. Kept for
 * {@link #KEEP} per workspace; saving System Settings refreshes it at once on this server ({@link #forget}).
 */
@Component
public class WorkspaceSettings implements BaobabSettingsProvider {
    static final Duration KEEP = Duration.ofSeconds(30);
    /** Site event sent once saved System Settings commit: carries the workspace id only. */
    public static final String TOPIC = "baobab.settings-changed";
    private volatile BaobabSiteEvents siteEvents;
    private static final int MAX_CACHED = 10_000;

    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Limits limits;

    public WorkspaceSettings(Environment environment, BaobabSessionProperties sessions, BaobabExceptionLogProperties exceptions,
                             @Value("${baobab.jobs.completed-retention-days:7}") int finishedJobDays,
                             @Value("${baobab.jobs.failed-retention-days:30}") int failedJobDays,
                             @Value("${baobab.reports.keep-files-days:30}") int reportFileDays,
                             @Value("${baobab.notifications.read-retention-days:90}") int readNotificationDays,
                             @Value("${baobab.notifications.banner-retention-days:14}") int endedBannerDays) {
        this.limits = new Limits(
                environment.getProperty("spring.session.timeout", Duration.class, Duration.ofMinutes(15)),
                sessions.maxLifetime(),
                Math.max(8, environment.getProperty("baobab.security.password.min-length", Integer.class, 12)),
                environment.getProperty("baobab.security.login-rate-limit.account-attempts", Integer.class, 10),
                environment.getProperty("spring.servlet.multipart.max-file-size", DataSize.class, DataSize.ofMegabytes(20)).toBytes(),
                exceptions.getRetentionDays(), finishedJobDays, failedJobDays, reportFileDays, readNotificationDays, endedBannerDays);
    }

    /** What the server allows, before any workspace setting. */
    public Limits limits() {
        return limits;
    }

    @Override
    public BaobabSettings current() {
        return of(TenantContext.current().map(execution -> execution.tenantId()).orElse(BaobabConstants.DEFAULT_TENANT));
    }

    @Override
    public BaobabSettings of(String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank() ? BaobabConstants.DEFAULT_TENANT : tenantId;
        Cached cached = cache.get(tenant);
        Instant now = Instant.now();
        if (cached != null && now.isBefore(cached.until())) return cached.settings();
        BaobabSettings settings = build(read(tenant));
        if (cache.size() >= MAX_CACHED) cache.clear();
        cache.put(tenant, new Cached(settings, now.plus(KEEP)));
        return settings;
    }

    /** True while this server keeps a workspace's settings. */
    boolean keeps(String tenantId) {
        return cache.containsKey(tenantId);
    }

    /** Drops a workspace's kept settings on this server. */
    public void forget(String tenantId) {
        if (tenantId != null) cache.remove(tenantId);
    }

    /**
     * System Settings were saved: drops this server's copy now and again once the save commits, and then tells the
     * other servers (with Redis) to drop theirs, so they read the new settings at once instead of within {@link #KEEP}.
     */
    public void saved(String tenantId) {
        forget(tenantId);
        CommittedEffects.run(() -> {
            forget(tenantId);
            var events = siteEvents;
            if (events == null || !events.sharedBetweenServers() || tenantId == null) return;
            try {
                events.publishSiteWide(TOPIC, Map.of("workspace", tenantId));
            } catch (RuntimeException failure) {
                // The other servers read the new settings when their copy expires.
            }
        });
    }

    @Autowired(required = false)
    void siteEvents(BaobabSiteEvents siteEvents) {
        this.siteEvents = siteEvents;
    }

    @BaobabOnSiteEvent(TOPIC)
    void savedElsewhere(SiteEvent event) {
        if (!event.fromHere()) forget(event.text("workspace"));
    }

    private static Map<String, Object> read(String tenant) {
        try {
            BaobabDocument document = TenantContext.callAs(TenantContext.system(tenant),
                    () -> Baobab.single(BaobabConstants.Resources.SYSTEM_SETTINGS));
            if (document == null) return Map.of();
            Map<String, Object> values = new HashMap<>(document.getData());
            Object minutes = document.fieldValue("confirmation_minutes");
            if (minutes != null) values.put("confirmation_minutes", minutes);
            return values;
        } catch (RuntimeException unreadable) {
            // Before the table exists (first start) or while it is being changed: the server's own settings apply.
            return Map.of();
        }
    }

    BaobabSettings build(Map<String, Object> values) {
        BaobabSettings.Regional defaults = BaobabSettings.Regional.defaults();
        BaobabSettings.Regional regional = new BaobabSettings.Regional(
                zone(text(values, "time_zone")),
                choice(text(values, "date_format"), BaobabSettings.Regional.DATE_FORMATS.keySet(), defaults.dateFormat()),
                choice(text(values, "time_format"), Set.of(BaobabSettings.Regional.TWELVE_HOUR, BaobabSettings.Regional.TWENTY_FOUR_HOUR), defaults.timeFormat()),
                day(text(values, "first_day_of_week")),
                choice(text(values, "number_format"), BaobabSettings.Regional.NUMBER_FORMATS.keySet(), defaults.numberFormat()),
                currency(text(values, "currency")),
                text(values, "currency_precision").isEmpty() ? 2 : Math.max(0, Math.min(4, number(values, "currency_precision"))));
        int confirmation = number(values, "confirmation_minutes") > 0 ? Math.min(15, number(values, "confirmation_minutes")) : 5;
        int idle = number(values, "idle_minutes");
        int hours = number(values, "session_hours");
        int length = number(values, "password_min_length");
        int attempts = number(values, "sign_in_attempts");
        BaobabSettings.Security security = new BaobabSettings.Security(
                Duration.ofMinutes(confirmation),
                idle > 0 ? min(Duration.ofMinutes(idle), limits.idleTimeout()) : limits.idleTimeout(),
                hours > 0 ? min(Duration.ofHours(hours), limits.sessionLifetime()) : limits.sessionLifetime(),
                length > 0 ? Math.min(72, Math.max(length, limits.passwordMinLength())) : limits.passwordMinLength(),
                attempts > 0 ? Math.max(3, Math.min(attempts, limits.signInAttempts())) : limits.signInAttempts());
        int megabytes = number(values, "max_upload_mb");
        BaobabSettings.Files files = new BaobabSettings.Files(
                megabytes > 0 ? Math.min(DataSize.ofMegabytes(megabytes).toBytes(), limits.maxUploadBytes()) : limits.maxUploadBytes(),
                types(values.get("blocked_file_types")),
                !Boolean.FALSE.equals(flag(values.get("remove_image_location"))));
        BaobabSettings.Housekeeping housekeeping = new BaobabSettings.Housekeeping(
                days(values, "exception_log_days", limits.exceptionLogDays()),
                days(values, "finished_job_days", limits.finishedJobDays()),
                days(values, "failed_job_days", limits.failedJobDays()),
                days(values, "report_file_days", limits.reportFileDays()),
                days(values, "read_notification_days", limits.readNotificationDays()),
                days(values, "ended_banner_days", limits.endedBannerDays()));
        BaobabSettings.Notice notice = new BaobabSettings.Notice(
                Boolean.TRUE.equals(flag(values.get("maintenance"))),
                text(values, "maintenance_message"));
        BaobabSettings.Backups backupDefaults = BaobabSettings.Backups.defaults();
        BaobabSettings.Backups backups = new BaobabSettings.Backups(
                !Boolean.FALSE.equals(flag(values.get("backup_enabled"))),
                time(text(values, "backup_time"), backupDefaults.at()),
                !Boolean.FALSE.equals(flag(values.get("backup_files"))),
                days(values, "backup_keep_days", backupDefaults.keepDays()),
                number(values, "backup_keep_at_least") > 0 ? Math.min(number(values, "backup_keep_at_least"), 1000) : backupDefaults.keepAtLeast());
        return new BaobabSettings(regional, security, files, housekeeping, notice, backups);
    }

    /** The server's own limits, from its configuration. */
    public record Limits(Duration idleTimeout, Duration sessionLifetime, int passwordMinLength, int signInAttempts,
                         long maxUploadBytes, int exceptionLogDays, int finishedJobDays, int failedJobDays,
                         int reportFileDays, int readNotificationDays, int endedBannerDays) {
    }

    private record Cached(BaobabSettings settings, Instant until) {
    }

    private static Duration min(Duration chosen, Duration limit) {
        return chosen.compareTo(limit) < 0 ? chosen : limit;
    }

    static String text(Map<String, Object> values, String field) {
        Object value = values.get(field);
        return value == null ? "" : value.toString().trim();
    }

    /** A whole number, or 0 when empty or not a number. */
    static int number(Map<String, Object> values, String field) {
        Object value = values.get(field);
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null || value.toString().isBlank() ? 0 : new BigDecimal(value.toString().trim()).intValue();
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }

    private static int days(Map<String, Object> values, String field, int otherwise) {
        int chosen = number(values, field);
        return chosen > 0 ? Math.min(chosen, 3650) : otherwise;
    }

    private static String choice(String value, Set<String> allowed, String otherwise) {
        return allowed.contains(value) ? value : otherwise;
    }

    /** A time of day such as 01:00; anything else is the default. */
    private static LocalTime time(String value, LocalTime otherwise) {
        try {
            return value.isEmpty() ? otherwise : LocalTime.parse(value.length() == 4 ? "0" + value : value);
        } catch (DateTimeException unreadable) {
            return otherwise;
        }
    }

    private static ZoneId zone(String value) {
        if (value.isEmpty()) return ZoneId.systemDefault();
        try {
            return ZoneId.of(value);
        } catch (DateTimeException unknown) {
            return ZoneId.systemDefault();
        }
    }

    private static DayOfWeek day(String value) {
        return switch (value) {
            case "Sunday" -> DayOfWeek.SUNDAY;
            case "Saturday" -> DayOfWeek.SATURDAY;
            default -> DayOfWeek.MONDAY;
        };
    }

    private static String currency(String value) {
        try {
            return value.isEmpty() ? "" : Currency.getInstance(value).getCurrencyCode();
        } catch (IllegalArgumentException unknown) {
            return "";
        }
    }

    /** The blocked types as lower-case extensions without dots. A MultiSelect stores them one per line or as a list. */
    static Set<String> types(Object value) {
        if (value == null) return Set.of();
        String joined = value instanceof Collection<?> list
                ? list.stream().map(Objects::toString).collect(Collectors.joining("\n")) : value.toString();
        return Arrays.stream(joined.split("[\\n,]"))
                .map(type -> type.trim().replaceFirst("^\\.", "").toLowerCase(Locale.ROOT))
                .filter(type -> !type.isEmpty() && type.length() <= 20)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Boolean flag(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        return value instanceof Boolean bool ? bool : Set.of("1", "true", "yes").contains(value.toString().trim().toLowerCase(Locale.ROOT));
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
