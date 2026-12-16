package com.baobab.core.job;

import com.baobab.core.exception.BaobabConfigurationException;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How many jobs may run at once on this server. A running job holds one connection for its execution fence and needs
 * another for its work, so together they must fit in the connection pool and leave some for requests.
 *
 * @param workers workers per queue after fitting
 * @param limit   jobs running at once over all queues; below the sum of the workers only when the pool cannot serve
 *                one job per queue
 */
record JobCapacity(Map<String, Integer> workers, int limit) {
    static final int CONNECTIONS_PER_JOB = 2;

    /** Fits the configured workers into the pool; the largest queue gives way first and every queue keeps one. */
    static JobCapacity fit(Map<String, Integer> configured, Integer poolSize) {
        Map<String, Integer> workers = new LinkedHashMap<>(configured);
        int total = total(workers);
        if (poolSize == null || total == 0) {
            return new JobCapacity(Collections.unmodifiableMap(workers), total);
        }
        if (poolSize < CONNECTIONS_PER_JOB) {
            throw new BaobabConfigurationException("Background jobs need a connection pool of at least " + CONNECTIONS_PER_JOB
                    + ". Raise baobab.datasource.maximum-pool-size, or set baobab.jobs.queues to 0 workers on this server.");
        }
        int limit = Math.min(total, Math.max(1, (poolSize - reserved(poolSize)) / CONNECTIONS_PER_JOB));
        while (total(workers) > limit) {
            Map.Entry<String, Integer> largest = workers.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
            if (largest.getValue() <= 1) {
                break;
            }
            largest.setValue(largest.getValue() - 1);
        }
        return new JobCapacity(Collections.unmodifiableMap(workers), limit);
    }

    /** Connections jobs never take: a fifth of the pool, and at least two. */
    private static int reserved(int poolSize) {
        return Math.max(2, poolSize / 5);
    }

    private static int total(Map<String, Integer> workers) {
        return workers.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** The pool's size by the name the common pools give it, or null when the data source has none. */
    static Integer poolSize(DataSource dataSource) {
        if (dataSource == null) {
            return null;
        }
        if (dataSource instanceof DelegatingDataSource wrapper) {
            return poolSize(wrapper.getTargetDataSource());
        }
        BeanWrapper pool = PropertyAccessorFactory.forBeanPropertyAccess(dataSource);
        for (String property : new String[]{"maximumPoolSize", "maxTotal", "maxActive", "maxPoolSize"}) {
            if (pool.isReadableProperty(property) && pool.getPropertyValue(property) instanceof Integer size && size > 0) {
                return size;
            }
        }
        return null;
    }
}
