package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.Instant;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _SystemMetric extends BaobabDocument {
    private String metricKey;
    private String metric;
    private String tags;
    private String instance;
    private Integer count;
    private BigDecimal averageMs;
    private Integer maxMs;
    private Instant since;
}
