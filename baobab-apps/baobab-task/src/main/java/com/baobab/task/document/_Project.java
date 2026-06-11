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
public abstract class _Project extends BaobabDocument {
    private String projectName;
    private String status;
    private LocalDate startDate;
    private LocalDate endDate;
    private UUID task;
    private Task taskDoc;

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
}
