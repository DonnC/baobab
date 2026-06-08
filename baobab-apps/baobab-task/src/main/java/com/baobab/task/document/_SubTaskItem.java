package com.baobab.task.document;

import com.baobab.core.document.BaobabDocument;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _SubTaskItem extends BaobabDocument {
    private String title;
    private String status;
    private LocalDate dueDate;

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

    public String getNotes() {
        Object value = getData().get("notes");
        return value == null ? null : value.toString();
    }

    public void setNotes(String notes) {
        if (notes == null) {
            getData().remove("notes");
            return;
        }
        getData().put("notes", notes);
    }
}
