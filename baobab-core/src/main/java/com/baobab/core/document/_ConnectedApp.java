package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.List;
import java.util.UUID;

/** Generated-style base for {@link ConnectedApp}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _ConnectedApp extends BaobabDocument {

    private String appName;
    private Boolean enabled;
    private String appType;
    private String clientId;
    private UUID role;
    private UUID serviceUser;
    private Boolean askConsent;

    public String getRedirectUris() { return readDataValue("redirect_uris", String.class); }
    public void setRedirectUris(String value) { putDataValue("redirect_uris", value); }

    public String getLogoutUris() { return readDataValue("logout_uris", String.class); }
    public void setLogoutUris(String value) { putDataValue("logout_uris", value); }
    public String getPreviousSecretHash() { return readDataValue("previous_secret_hash", String.class); }
    public void setPreviousSecretHash(String value) { putDataValue("previous_secret_hash", value); }
    public String getPreviousSecretUntil() { return readDataValue("previous_secret_until", String.class); }
    public void setPreviousSecretUntil(String value) { putDataValue("previous_secret_until", value); }
    public String getBackchannelLogoutUri() { return readDataValue("backchannel_logout_uri", String.class); }
    public void setBackchannelLogoutUri(String value) { putDataValue("backchannel_logout_uri", value); }

    @SuppressWarnings("unchecked")
    public List<String> getScopes() { return readDataValue("scopes", List.class); }
    public void setScopes(List<String> value) { putDataValue("scopes", value); }

    public Object getLogo() { return getData().get("logo"); }
    public void setLogo(Object value) { putDataValue("logo", value); }

    public String getClientSecretHash() { return readDataValue("client_secret_hash", String.class); }
    public void setClientSecretHash(String value) { putDataValue("client_secret_hash", value); }
}
