package com.baobab.task.document;

import com.baobab.core.document.BaobabDocument;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Framework-owned generated private Task document model.
 *
 * <p>
 * This class represents what Baobab's generator would own for the Task
 * document: typed physical fields plus dynamic JSONB-backed accessors.
 * </p>
 */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public class _Task extends BaobabDocument {

    private String subject;
    private String status;
    private String priority;
    private LocalDate dueDate;
    private UUID project;
    private Project projectDoc;
    private List<SubTaskItem> subTaskItems = new ArrayList<>();

    public String getDescription() {
        Object value = getData().get("description");
        return value == null ? null : value.toString();
    }

    public void setDescription(String description) {
        if (description == null) {
            getData().remove("description");
            return;
        }
        getData().put("description", description);
    }

    public String getAssignedTo() {
        Object value = getData().get("assigned_to");
        return value == null ? null : value.toString();
    }

    public void setAssignedTo(String assignedTo) {
        if (assignedTo == null) {
            getData().remove("assigned_to");
            return;
        }
        getData().put("assigned_to", assignedTo);
    }

    public String getCompletionArtifactUrl() {
        Object value = getData().get("completion_artifact_url");
        return value == null ? null : value.toString();
    }

    public void setCompletionArtifactUrl(String completionArtifactUrl) {
        if (completionArtifactUrl == null) {
            getData().remove("completion_artifact_url");
            return;
        }
        getData().put("completion_artifact_url", completionArtifactUrl);
    }
}
