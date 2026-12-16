package com.baobab.server.branding;

/** What clients need to present the product: names, colours and image links. Nothing else leaves the server. */
public record BrandingView(String productName, String brandColor, String sidebarColor, String logoUrl,
                           String logoDarkUrl, String faviconUrl, String supportUrl, boolean showPoweredBy,
                           String signInHeading, String signInMessage, String signInBackgroundUrl, String termsUrl,
                           String privacyUrl) {
}
