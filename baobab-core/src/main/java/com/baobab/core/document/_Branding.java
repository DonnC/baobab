package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Branding extends BaobabDocument {

    // Text, colour and flag values have their own columns; images are stored in additional_data.
    private Boolean enabled;
    private String productName;
    private String brandColor;
    private String sidebarColor;
    private String supportUrl;
    private Boolean showPoweredBy;
    private String signInHeading;
    private String termsUrl;
    private String privacyUrl;

    public String getSignInMessage() { return readDataValue("sign_in_message", String.class); }
    public void setSignInMessage(String value) { putDataValue("sign_in_message", value); }

    public Object getSignInBackground() { return getData().get("sign_in_background"); }
    public void setSignInBackground(Object value) { putDataValue("sign_in_background", value); }

    public String getPrintHeader() { return readDataValue("print_header", String.class); }
    public void setPrintHeader(String value) { putDataValue("print_header", value); }

    public String getPrintFooter() { return readDataValue("print_footer", String.class); }
    public void setPrintFooter(String value) { putDataValue("print_footer", value); }

    public String getSignInCss() { return readDataValue("sign_in_css", String.class); }
    public void setSignInCss(String value) { putDataValue("sign_in_css", value); }

    public Object getLogo() { return getData().get("logo"); }
    public void setLogo(Object value) { putDataValue("logo", value); }

    public Object getLogoDark() { return getData().get("logo_dark"); }
    public void setLogoDark(Object value) { putDataValue("logo_dark", value); }

    public Object getFavicon() { return getData().get("favicon"); }
    public void setFavicon(Object value) { putDataValue("favicon", value); }
}
