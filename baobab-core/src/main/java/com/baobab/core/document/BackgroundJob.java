package com.baobab.core.document;

import lombok.Getter;
import lombok.Setter;

public class BackgroundJob extends _BackgroundJob {
    @Getter @Setter private String queueName;
    @Getter @Setter private String label;
}
