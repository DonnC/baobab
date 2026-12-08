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
    public static final String NAME = "Branding";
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
        if (isNew(branding)) {
            branding.setName(NAME);
        } else if (!NAME.equals(branding.getName())) {
            throw new BaobabValidationException("A workspace has one Branding record, named " + NAME + ".");
        }
        branding.setProductName(trimmed(branding.getProductName()));
        branding.setBrandColor(colour(branding.getBrandColor(), "Brand Colour"));
        branding.setSidebarColor(colour(branding.getSidebarColor(), "Sidebar Colour"));
        branding.setSupportUrl(link(branding.getSupportUrl(), "Support Link"));
        image(branding.getLogo(), "Logo");
        image(branding.getLogoDark(), "Logo on Dark");
        image(branding.getFavicon(), "Favicon");
    }

    /** Site settings with the workspace's Branding record over them. */
    public BrandingView resolve(String workspace) {
        Optional<Branding> record = TenantContext.callAs(TenantContext.system(workspace), () -> getDocument(BaobabConstants.Resources.BRANDING, NAME));
        Branding branding = record.orElseGet(Branding::new);
        return TenantContext.callAs(TenantContext.system(workspace), () -> new BrandingView(
                first(branding.getProductName(), site.getProductName()),
                first(colourOrNull(branding.getBrandColor()), colourOrNull(site.getBrandColor())),
                first(colourOrNull(branding.getSidebarColor()), colourOrNull(site.getSidebarColor())),
                first(publicUrl(branding.getLogo()), site.getLogoUrl()),
                first(publicUrl(branding.getLogoDark()), site.getLogoDarkUrl()),
                first(publicUrl(branding.getFavicon()), site.getFaviconUrl()),
                first(branding.getSupportUrl(), site.getSupportUrl()),
                branding.getShowPoweredBy() == null ? site.isShowPoweredBy() : branding.getShowPoweredBy()));
    }

    private void image(Object value, String label) {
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

    private String publicUrl(Object value) {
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
