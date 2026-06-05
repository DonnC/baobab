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
 * <p>This class represents what Baobab's generator would own for the Task
 * document: typed field declarations plus the synchronization logic that keeps
 * those fields aligned with the hybrid dynamic data map used by persistence.</p>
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
    public Map<String, Object> getData() {
        return super.getData();
    }

    @Override
    public void setAdditionalData(Map<String, Object> values) {
        super.setAdditionalData(values);
    }

    @Override
    public void syncTypedFieldsFromData() {
        subject = stringValue("subject");
        description = stringValue("description");
        status = stringValue("status");
        priority = stringValue("priority");
        dueDate = localDateValue("due_date");
        assignedTo = stringValue("assigned_to");
    }

    @Override
    public void syncDataFromTypedFields() {
        putIfNotNull("subject", subject);
        putIfNotNull("description", description);
        putIfNotNull("status", status);
        putIfNotNull("priority", priority);
        putIfNotNull("due_date", dueDate);
        putIfNotNull("assigned_to", assignedTo);
    }
}
