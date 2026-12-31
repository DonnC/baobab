package com.baobab.server.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalized datasource settings for the Baobab runtime.
 *
 * <p>The project keeps datasource configuration under the Baobab namespace so
 * the framework can stay YAML-first and opt into persistence explicitly without
 * forcing database bootstrap in every environment.</p>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "baobab.datasource")
public class BaobabDataSourceProperties {

    private String url;
    private String username;
    private String password;
    private String driverClassName;
    private int maximumPoolSize = 14;
    /** Connections kept open while idle; 0 lets an idle server close them all (pay-per-connection databases). */
    private int minimumIdle = 0;
    private long connectionTimeoutMs = 30000;
    /** On PostgreSQL, the longest any one statement of Baobab's own may run, such as 15min; empty or 0 is no limit. */
    private String statementTimeout = "";
}
