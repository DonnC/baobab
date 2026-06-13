package com.baobab.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "baobab.bootstrap")
public class BaobabBootstrapProperties {

    private String workspaceRoot;
    private String appsDirectory = "baobab-apps";

    public String getWorkspaceRoot() {
        return workspaceRoot;
    }

    public void setWorkspaceRoot(String workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    public String getAppsDirectory() {
        return appsDirectory;
    }

    public void setAppsDirectory(String appsDirectory) {
        this.appsDirectory = appsDirectory;
    }
}
