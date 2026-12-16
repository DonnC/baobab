package com.baobab.server.testing;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import javax.sql.DataSource;
import java.lang.reflect.*;
import java.sql.*;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Counts JDBC execution attempts, not disk writes or SQL durations. Does not retain SQL/parameters. */
@Configuration
@Profile("load-test")
public class BenchmarkSqlCounters {
    private static final AtomicLong EXECUTIONS = new AtomicLong();
    private static final AtomicLong BATCHES = new AtomicLong();
    private static final AtomicLong AFFECTED = new AtomicLong();
    public static Map<String, Long> snapshot() {
        return Map.of("executionAttempts", EXECUTIONS.get(), "batchExecutions", BATCHES.get(),
                "jdbcAffectedRows", AFFECTED.get());
    }

    @Bean public static BeanPostProcessor benchmarkDataSourceInstrumentation() {
        return new BeanPostProcessor() {
            @Override public Object postProcessAfterInitialization(Object bean, String name) {
                // A wrapper hands its calls to the pool, which is counted already.
                return bean instanceof DataSource ds && !(bean instanceof DelegatingDataSource) ? instrument(ds) : bean;
            }
        };
    }

    static DataSource instrument(DataSource source) {
        return new DelegatingDataSource(source) {
            @Override public Connection getConnection() throws SQLException { return connection(super.getConnection()); }
            @Override public Connection getConnection(String user, String password) throws SQLException {
                return connection(super.getConnection(user, password));
            }
        };
    }
    private static Connection connection(Connection target) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = invoke(target, method, args);
                    if (result instanceof Statement statement) {
                        Class<?> type = result instanceof CallableStatement ? CallableStatement.class :
                                result instanceof PreparedStatement ? PreparedStatement.class : Statement.class;
                        return Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type}, (p, m, a) -> {
                            boolean execute = m.getName().startsWith("execute");
                            boolean batch = m.getName().equals("executeBatch") || m.getName().equals("executeLargeBatch");
                            if (execute) EXECUTIONS.incrementAndGet();
                            if (batch) BATCHES.incrementAndGet();
                            Object value = invoke(statement, m, a);
                            if (execute) {
                                if (value instanceof Integer n && n > 0) AFFECTED.addAndGet(n);
                                else if (value instanceof Long n && n > 0) AFFECTED.addAndGet(n);
                                else if (value instanceof int[] counts) { for (int n : counts) if (n > 0) AFFECTED.addAndGet(n); }
                                else if (value instanceof long[] counts) { for (long n : counts) if (n > 0) AFFECTED.addAndGet(n); }
                            }
                            return value;
                        });
                    }
                    return result;
                });
    }
    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }
}
