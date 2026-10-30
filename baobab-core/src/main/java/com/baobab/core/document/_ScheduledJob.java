package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.Instant;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _ScheduledJob extends BaobabDocument {
    private String jobName;
    private String schedule;
    private Boolean enabled;
    private Instant nextRunAt;
    private Instant lastRunAt;
    private String lastStatus;
    private String lastJob;
    private String beanName;
    private String methodName;
    private String defaultSchedule;

    // Text fields are stored in additional_data, not in their own columns.
    public String getDescription() {
        return readDataValue("description", String.class);
    }

    public void setDescription(String description) {
        putDataValue("description", description);
    }
}
