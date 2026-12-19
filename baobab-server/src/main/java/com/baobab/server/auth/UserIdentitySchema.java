package com.baobab.server.auth;

import com.baobab.core.generator.BaobabMigrationService;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(215)
public class UserIdentitySchema implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public UserIdentitySchema(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @Override public void run(ApplicationArguments args) {
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:user-identities",
                "com/baobab/core/security/user-identity-changelog.xml", getClass().getClassLoader());
    }
}
