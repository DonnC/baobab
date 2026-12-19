package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link AppHome}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _AppHome extends BaobabDocument {

    private String appId;
    private String forUser;

    public String getPage() {
        return readDataValue("page", String.class);
    }

    public void setPage(String page) {
        putDataValue("page", page);
    }

    public String getBasedOn() {
        return readDataValue("based_on", String.class);
    }

    public void setBasedOn(String basedOn) {
        putDataValue("based_on", basedOn);
    }
}
