package com.baobab.task.document;

import com.baobab.core.document.BaobabDocument;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Timesheet extends BaobabDocument {
    private String userId;
    private UUID project;
    private UUID task;
    private Double hours;
    private LocalDate logDate;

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
