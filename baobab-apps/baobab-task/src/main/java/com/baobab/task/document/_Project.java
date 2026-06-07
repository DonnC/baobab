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
public abstract class _Project extends OrgDocument {
    private String projectName;
    private String status;
    private String description;
    private LocalDate startDate;
    private LocalDate endDate;

    @Override
    public void syncTypedFieldsFromData() {
        Map<String, Object> data = getData();
        projectName = data.get("project_name") != null ? data.get("project_name").toString() : null;
        status = data.get("status") != null ? data.get("status").toString() : null;
        description = data.get("description") != null ? data.get("description").toString() : null;

        Object sDate = data.get("start_date");
        startDate = sDate instanceof LocalDate ld ? ld : (sDate != null ? LocalDate.parse(sDate.toString()) : null);

        Object eDate = data.get("end_date");
        endDate = eDate instanceof LocalDate ld ? ld : (eDate != null ? LocalDate.parse(eDate.toString()) : null);
    }

    @Override
    public void syncDataFromTypedFields() {
        Map<String, Object> data = getData();
        if (projectName != null)
            data.put("project_name", projectName);
        if (status != null)
            data.put("status", status);
        if (description != null)
            data.put("description", description);
        if (startDate != null)
            data.put("start_date", startDate);
        if (endDate != null)
            data.put("end_date", endDate);
    }
}
