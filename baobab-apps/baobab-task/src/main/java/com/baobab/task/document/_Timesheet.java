package com.baobab.task.document;

import com.baobab.core.document.OrgDocument;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.util.Map;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Timesheet extends OrgDocument {
    private String userId;
    private String project;
    private String task;
    private Double hours;
    private LocalDate logDate;
    private String notes;

    @Override
    public void syncTypedFieldsFromData() {
        Map<String, Object> data = getData();
        userId = data.get("user_id") != null ? data.get("user_id").toString() : null;
        project = data.get("project") != null ? data.get("project").toString() : null;
        task = data.get("task") != null ? data.get("task").toString() : null;

        Object hrs = data.get("hours");
        if (hrs instanceof Number) {
            hours = ((Number) hrs).doubleValue();
        } else if (hrs != null) {
            hours = Double.parseDouble(hrs.toString());
        }

        Object lDate = data.get("log_date");
        logDate = lDate instanceof LocalDate ld ? ld : (lDate != null ? LocalDate.parse(lDate.toString()) : null);

        notes = data.get("notes") != null ? data.get("notes").toString() : null;
    }

    @Override
    public void syncDataFromTypedFields() {
        Map<String, Object> data = getData();
        if (userId != null)
            data.put("user_id", userId);
        if (project != null)
            data.put("project", project);
        if (task != null)
            data.put("task", task);
        if (hours != null)
            data.put("hours", hours);
        if (logDate != null)
            data.put("log_date", logDate);
        if (notes != null)
            data.put("notes", notes);
    }
}
