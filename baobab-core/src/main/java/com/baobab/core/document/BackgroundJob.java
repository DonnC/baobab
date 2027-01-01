package com.baobab.core.document;

import lombok.Getter;
import lombok.Setter;

public class BackgroundJob extends _BackgroundJob {
    @Getter @Setter private String queueName;
    /** Jobs in one queue take turns by lane; empty means the job's owner. */
    @Getter @Setter private String lane;
    @Getter @Setter private String label;
}
