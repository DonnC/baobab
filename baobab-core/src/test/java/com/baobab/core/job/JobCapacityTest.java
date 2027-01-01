package com.baobab.core.job;

import com.baobab.core.exception.BaobabConfigurationException;
import org.junit.jupiter.api.Test;

import java.util.Map;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobCapacityTest {
    private static final Map<String, Integer> DEFAULTS = new JobQueues("short:1,normal:2,long:1").workers();

    @Test
    void theDefaultWorkersFitTheDefaultPool() {
        assertThat(JobCapacity.fit(DEFAULTS, 10)).isEqualTo(new JobCapacity(DEFAULTS, 4));
    }

    @Test
    void theLargestQueueGivesWayFirst() {
        JobCapacity capacity = JobCapacity.fit(new JobQueues("short:1,normal:8,long:2").workers(), 12);
        assertThat(capacity.workers()).containsEntry("short", 1).containsEntry("normal", 2).containsEntry("long", 2);
        assertThat(capacity.limit()).isEqualTo(5);
    }

    @Test
    void everyQueueKeepsAWorkerAndTheyShareTheLimit() {
        JobCapacity capacity = JobCapacity.fit(DEFAULTS, 4);
        assertThat(capacity.workers().values()).containsOnly(1);
        assertThat(capacity.limit()).isEqualTo(1);
        assertThat(JobCapacity.fit(new JobQueues("normal:0").workers(), 1).limit()).isZero();
    }

    @Test
    void aPoolThatCannotRunOneJobIsRefusedAndAnUnknownPoolIsNotLimited() {
        assertThatThrownBy(() -> JobCapacity.fit(DEFAULTS, 1)).isInstanceOf(BaobabConfigurationException.class);
        assertThat(JobCapacity.fit(DEFAULTS, JobCapacity.poolSize(null)).limit()).isEqualTo(4);
        assertThat(JobCapacity.poolSize(new DriverManagerDataSource())).isNull();
    }
}
