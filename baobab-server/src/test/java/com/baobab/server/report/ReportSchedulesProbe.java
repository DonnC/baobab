package com.baobab.server.report;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/** Reaches the package-private parts of report schedules from tests in other packages. */
@Component
public class ReportSchedulesProbe {
    private final ReportSchedules schedules;

    ReportSchedulesProbe(ReportSchedules schedules) {
        this.schedules = schedules;
    }

    public int queueDue(Instant now) {
        return schedules.queueDue(now);
    }

    public static String cron(Map<String, Object> choices) {
        return ReportSchedules.cron(choices);
    }
}
