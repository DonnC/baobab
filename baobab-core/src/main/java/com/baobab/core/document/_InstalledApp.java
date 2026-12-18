package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _InstalledApp extends BaobabDocument {

    private String appId;
    private String artifactId;
    private String appName;
    private String appLabel;
    private String packageName;
    private String appVersion;
    private String manifestVersion;
    private Boolean enabled;
    private Boolean installed;
    private Integer installOrder;

    public String getAuthor() {
        return readDataValue("author", String.class);
    }

    public void setAuthor(String author) {
        putDataValue("author", author);
    }

    public String getAuthorEmail() {
        return readDataValue("author_email", String.class);
    }

    public void setAuthorEmail(String authorEmail) {
        putDataValue("author_email", authorEmail);
    }

    public String getDescription() {
        return readDataValue("description", String.class);
    }

    public void setDescription(String description) {
        putDataValue("description", description);
    }
}
