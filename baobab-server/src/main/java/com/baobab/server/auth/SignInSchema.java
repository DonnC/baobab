package com.baobab.server.auth;

import com.baobab.core.generator.BaobabMigrationService;

import javax.sql.DataSource;

/** The tables Spring Session keeps sessions in. They belong to this deployment, not to a workspace's documents. */
public class SignInSchema {

    public SignInSchema(DataSource dataSource) {
        new BaobabMigrationService(dataSource).executeClasspathMigrationIfChanged("framework:sign-in",
                "com/baobab/server/auth/sign-in-changelog.xml", SignInSchema.class.getClassLoader());
    }
}
