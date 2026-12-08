package com.baobab.server.branding;

import com.baobab.core.utils.BaobabConstants;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Site branding set at deployment, for example by the runtime installer. A workspace's Branding record in Desk
 * overrides any value. {@code workspace} is the workspace whose Branding the sign-in page shows.
 */
@ConfigurationProperties(prefix = "baobab.branding")
public class BaobabBrandingProperties {
    private String productName = "Baobab";
    private String brandColor;
    private String sidebarColor;
    private String logoUrl;
    private String logoDarkUrl;
    private String faviconUrl;
    private String supportUrl;
    private boolean showPoweredBy = true;
    private String workspace = BaobabConstants.DEFAULT_TENANT;

    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getBrandColor() { return brandColor; }
    public void setBrandColor(String brandColor) { this.brandColor = brandColor; }
    public String getSidebarColor() { return sidebarColor; }
    public void setSidebarColor(String sidebarColor) { this.sidebarColor = sidebarColor; }
    public String getLogoUrl() { return logoUrl; }
    public void setLogoUrl(String logoUrl) { this.logoUrl = logoUrl; }
    public String getLogoDarkUrl() { return logoDarkUrl; }
    public void setLogoDarkUrl(String logoDarkUrl) { this.logoDarkUrl = logoDarkUrl; }
    public String getFaviconUrl() { return faviconUrl; }
    public void setFaviconUrl(String faviconUrl) { this.faviconUrl = faviconUrl; }
    public String getSupportUrl() { return supportUrl; }
    public void setSupportUrl(String supportUrl) { this.supportUrl = supportUrl; }
    public boolean isShowPoweredBy() { return showPoweredBy; }
    public void setShowPoweredBy(boolean showPoweredBy) { this.showPoweredBy = showPoweredBy; }
    public String getWorkspace() { return workspace; }
    public void setWorkspace(String workspace) { this.workspace = workspace; }
}
