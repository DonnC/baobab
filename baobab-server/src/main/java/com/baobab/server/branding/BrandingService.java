package com.baobab.server.branding;

import com.baobab.core.document.Branding;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.files.BaobabFileService;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One Branding record per workspace, always named {@value #NAME}. Values are checked strictly because the sign-in
 * page shows them to everyone: colours are hex, links are http(s), images are public PNG, JPEG, WebP or ICO files.
 */
@Service
public class BrandingService extends DocumentService<Branding> {
    public static final String NAME = BaobabConstants.Resources.BRANDING;
    private static final Pattern COLOUR = Pattern.compile("#[0-9A-Fa-f]{6}");
    private static final Set<String> IMAGES = Set.of("image/png", "image/jpeg", "image/webp", "image/x-icon", "image/vnd.microsoft.icon");

    private final BaobabFileService files;
    private final BaobabBrandingProperties site;

    public BrandingService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, BaobabFileService files,
                           BaobabBrandingProperties site) {
        super(baobabDB, resourceRegistry, Branding.class);
        this.files = files;
        this.site = site;
    }

    @Override
    protected void validate(Branding branding) {
        branding.setProductName(trimmed(branding.getProductName()));
        branding.setBrandColor(colour(branding.getBrandColor(), "Brand Colour"));
        branding.setSidebarColor(colour(branding.getSidebarColor(), "Sidebar Colour"));
        branding.setSupportUrl(link(branding.getSupportUrl(), "Support Link"));
        image(branding.getLogo(), "Logo");
        image(branding.getLogoDark(), "Logo on Dark");
        image(branding.getFavicon(), "Favicon");
        branding.setSignInHeading(trimmed(branding.getSignInHeading()));
        branding.setTermsUrl(link(branding.getTermsUrl(), "Terms Link"));
        branding.setPrivacyUrl(link(branding.getPrivacyUrl(), "Privacy Link"));
        image(branding.getSignInBackground(), "Background");
        String css = branding.getSignInCss();
        if (css != null && css.contains("<")) {
            throw new BaobabValidationException("Styles must be CSS only.");
        }
    }

    /** Site settings with the workspace's Branding record over them. */
    /**
     * The workspace's printout letterhead: header and footer as cleaned HTML. Kept apart from {@link #resolve},
     * which the sign-in page sends to anyone, though neither is secret. Plain text without HTML prints one line each.
     */
    public PrintLines printLines(String workspace) {
        Optional<Branding> record = TenantContext.callAs(TenantContext.system(workspace), () -> getDocument(BaobabConstants.Resources.BRANDING, NAME));
        Branding branding = record.filter(saved -> !Boolean.FALSE.equals(saved.getEnabled())).orElseGet(Branding::new);
        String header = trimmed(branding.getPrintHeader());
        return new PrintLines(letterhead(header), letterhead(branding.getPrintFooter()), header != null && header.contains("<"));
    }

    /**
     * Header and footer HTML, already cleaned; {@code {logo}} and {@code {product}} are still to be filled in.
     * {@code headerReplacesBrand}: the header is HTML and takes the place of the logo and name; plain lines print under them.
     */
    public record PrintLines(String header, String footer, boolean headerReplacesBrand) {}

    /** Most a letterhead part may hold; a logo belongs in Branding's Logo and is placed with {@code {logo}}. */
    static final int MAX_LETTERHEAD = 50_000;

    /** What a letterhead may use: layout, inline styles, tables and images embedded or placed with {logo}; no links, scripts or outside files. */
    private static final org.jsoup.safety.Safelist LETTERHEAD = org.jsoup.safety.Safelist.relaxed()
            .removeTags("a").addTags("span", "s", "u", "hr", "font", "center", "small", "big")
            .addAttributes(":all", "style", "align", "valign", "width", "height", "colspan", "rowspan", "cellpadding", "cellspacing", "border")
            .removeProtocols("img", "src", "http", "https").addProtocols("img", "src", "data").preserveRelativeLinks(false);

    static String letterhead(String value) {
        String text = trimmed(value);
        if (text == null) return "";
        if (text.length() > MAX_LETTERHEAD) text = text.substring(0, MAX_LETTERHEAD);
        if (!text.contains("<")) {
            // Plain lines, as Branding used to take them.
            return String.join("<br/>", text.lines().map(String::trim).filter(line -> !line.isEmpty()).limit(20)
                    .map(line -> org.jsoup.nodes.Entities.escape(line)).toList());
        }
        // {logo} in an image's source survives cleaning as a marker, filled with the logo when printing.
        String marked = text.replace("{logo}", "data:image/png;base64,BAOBABLOGO");
        String clean = org.jsoup.Jsoup.clean(marked, "", LETTERHEAD, new org.jsoup.nodes.Document.OutputSettings().prettyPrint(false));
        // Styles that fetch files from elsewhere are dropped: the PDF engine must not reach out while printing.
        return clean.replaceAll("(?i)url\\s*\\([^)]*\\)", "none").replace("data:image/png;base64,BAOBABLOGO", "{logo}");
    }

    public BrandingView resolve(String workspace) {
        Optional<Branding> record = TenantContext.callAs(TenantContext.system(workspace), () -> getDocument(BaobabConstants.Resources.BRANDING, NAME));
        // A switched-off record keeps its values but the workspace shows the site's own look.
        Branding branding = record.filter(saved -> !Boolean.FALSE.equals(saved.getEnabled())).orElseGet(Branding::new);
        return TenantContext.callAs(TenantContext.system(workspace), () -> new BrandingView(
                first(branding.getProductName(), site.getProductName()),
                first(colourOrNull(branding.getBrandColor()), colourOrNull(site.getBrandColor())),
                first(colourOrNull(branding.getSidebarColor()), colourOrNull(site.getSidebarColor())),
                first(publicUrl(branding.getLogo()), site.getLogoUrl()),
                first(publicUrl(branding.getLogoDark()), site.getLogoDarkUrl()),
                first(publicUrl(branding.getFavicon()), site.getFaviconUrl()),
                first(branding.getSupportUrl(), site.getSupportUrl()),
                branding.getShowPoweredBy() == null ? site.isShowPoweredBy() : branding.getShowPoweredBy(),
                trimmed(branding.getSignInHeading()),
                trimmed(branding.getSignInMessage()),
                publicUrl(branding.getSignInBackground()),
                branding.getTermsUrl(),
                branding.getPrivacyUrl()));
    }

    /** The workspace's own styles for the sign-in page, or an empty text. */
    public String signInStyles(String workspace) {
        return TenantContext.callAs(TenantContext.system(workspace), () -> getDocument(BaobabConstants.Resources.BRANDING, NAME))
                .filter(saved -> !Boolean.FALSE.equals(saved.getEnabled()))
                .map(Branding::getSignInCss).filter(css -> !css.contains("<")).orElse("");
    }

    /** Refuses anything but a public image, as pages shown before sign-in need. */
    public void image(Object value, String label) {
        UUID fileId = BaobabFileService.fileIdOf(value).orElse(null);
        if (value != null && !(value instanceof String text && text.isBlank()) && fileId == null) {
            throw new BaobabValidationException(label + " must be an uploaded image.");
        }
        if (fileId == null) return;
        try {
            files.requirePublicFile(fileId);
        } catch (RuntimeException notPublic) {
            throw new BaobabValidationException(label + " must be a public file.");
        }
        MediaType type = files.resolveMediaType(fileId);
        if (!IMAGES.contains(type.getType() + "/" + type.getSubtype())) {
            throw new BaobabValidationException(label + " must be a PNG, JPEG, WebP or ICO image.");
        }
    }

    /** The workspace's logo as a data URI for printouts, when it is set, switched on and at most 512 KB. */
    public Optional<String> logoDataUri(String workspace) {
        Optional<Branding> record = TenantContext.callAs(TenantContext.system(workspace), () -> getDocument(BaobabConstants.Resources.BRANDING, NAME))
                .filter(saved -> !Boolean.FALSE.equals(saved.getEnabled()));
        Optional<UUID> fileId = record.flatMap(saved -> BaobabFileService.fileIdOf(saved.getLogo()));
        if (fileId.isEmpty()) return Optional.empty();
        try {
            MediaType type = files.resolveMediaType(fileId.get());
            if (!IMAGES.contains(type.getType() + "/" + type.getSubtype()) || "x-icon".equals(type.getSubtype())) return Optional.empty();
            try (java.io.InputStream in = files.loadContent(fileId.get()).getInputStream()) {
                byte[] bytes = in.readNBytes(512 * 1024 + 1);
                if (bytes.length > 512 * 1024) return Optional.empty();
                return Optional.of("data:" + type.getType() + "/" + type.getSubtype() + ";base64," + java.util.Base64.getEncoder().encodeToString(bytes));
            }
        } catch (Exception unreadable) {
            return Optional.empty();
        }
    }

    /** Where the browser loads a public image from, or null. */
    public String publicUrl(Object value) {
        UUID fileId = BaobabFileService.fileIdOf(value).orElse(null);
        if (fileId == null) return null;
        try {
            files.requirePublicFile(fileId);
            return files.getMedia(fileId).url();
        } catch (RuntimeException gone) {
            return null;
        }
    }


    private static String colour(String value, String label) {
        String text = trimmed(value);
        if (text != null && !COLOUR.matcher(text).matches()) {
            throw new BaobabValidationException(label + " must be a colour like #16895A.");
        }
        return text == null ? null : text.toUpperCase();
    }

    private static String colourOrNull(String value) {
        return value != null && COLOUR.matcher(value.trim()).matches() ? value.trim().toUpperCase() : null;
    }

    private static String link(String value, String label) {
        String text = trimmed(value);
        if (text != null && !text.matches("(?i)https?://[^\\s\"'<>]+")) {
            throw new BaobabValidationException(label + " must start with https:// or http://.");
        }
        return text;
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String first(String preferred, String fallback) {
        return preferred != null && !preferred.isBlank() ? preferred : fallback;
    }
}
