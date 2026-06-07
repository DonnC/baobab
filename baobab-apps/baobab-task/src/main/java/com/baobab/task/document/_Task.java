package com.baobab.task.document;

import com.baobab.core.document.OrgDocument;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.util.Map;

/**
 * Framework-owned generated private Task document model.
 *
 * <p>
 * This class represents what Baobab's generator would own for the Task
 * document: typed field declarations plus the synchronization logic that keeps
 * those fields aligned with the hybrid dynamic data map used by persistence.
 * </p>
 */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public class _Task extends OrgDocument {

    private String subject;
    private String description;
    private String status;
    private String priority;
    private LocalDate dueDate;
    private String assignedTo;

    @Override
    public void syncTypedFieldsFromData() {
        Map<String, Object> data = getData();
        subject = data.get("subject") != null ? data.get("subject").toString() : null;
        description = data.get("description") != null ? data.get("description").toString() : null;
        status = data.get("status") != null ? data.get("status").toString() : null;
        priority = data.get("priority") != null ? data.get("priority").toString() : null;
        Object rawDate = data.get("due_date");
        dueDate = rawDate instanceof LocalDate ld ? ld
                : (rawDate != null ? LocalDate.parse(rawDate.toString()) : null);
        assignedTo = data.get("assigned_to") != null ? data.get("assigned_to").toString() : null;
    }

    @Override
    public void syncDataFromTypedFields() {
        Map<String, Object> data = getData();
        if (subject != null)
            data.put("subject", subject);
        if (description != null)
            data.put("description", description);
        if (status != null)
            data.put("status", status);
        if (priority != null)
            data.put("priority", priority);
        if (dueDate != null)
            data.put("due_date", dueDate);
        if (assignedTo != null)
            data.put("assigned_to", assignedTo);
    }
}
