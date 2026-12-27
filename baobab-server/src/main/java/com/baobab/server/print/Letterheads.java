package com.baobab.server.print;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Entities;
import org.jsoup.safety.Safelist;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Letterhead records: the header and footer HTML a Print Layout prints on every page. A layout's own letterhead comes
 * first, then the workspace's Default one; with neither, the page shows the Branding logo and name. Read as the system:
 * letterheads are not secret, and anyone who may print a record may print it with one. Baobab ships two letterheads.
 */
@Slf4j
@Component
class Letterheads implements ApplicationRunner {

    /** Most each part may hold; a logo belongs in Branding and is placed with {@code {logo}}. */
    static final int MAX_PART = 50_000;

    /** Header and footer, cleaned; placeholders are filled when printing. The header replaces the logo and name when it is HTML. */
    record Parts(String header, String footer, boolean headerReplacesBrand) {
        static final Parts NONE = new Parts("", "", false);
    }

    /** What a letterhead may use: layout, inline styles, tables and embedded images; no links, scripts or outside files. */
    private static final Safelist ALLOWED = Safelist.relaxed()
            .removeTags("a").addTags("span", "s", "u", "hr", "font", "center", "small", "big")
            .addAttributes(":all", "style", "align", "valign", "width", "height", "colspan", "rowspan", "cellpadding", "cellspacing", "border")
            .addAttributes("img", "data-barcode", "data-value", "data-size", "data-height", "data-color", "data-label")
            .removeProtocols("img", "src", "http").preserveRelativeLinks(false);
    private static final String IMAGE_MARK = "https://image.invalid/";
    private static final java.util.regex.Pattern EMBEDDED = java.util.regex.Pattern.compile("data:image/(?:png|jpe?g|gif|webp);base64,[A-Za-z0-9+/=\\s]+");
    /** The placeholders a letterhead may use, as in Baobab's other templates; spaces inside the braces are optional. */
    static final String LOGO_PLACEHOLDER = "{{ branding.logo }}";
    static final java.util.regex.Pattern LOGO = java.util.regex.Pattern.compile("\\{\\{\\s*branding\\.logo\\s*}}");
    static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("\\{\\{\\s*branding\\.name\\s*}}");
    static final java.util.regex.Pattern COLOR = java.util.regex.Pattern.compile("\\{\\{\\s*branding\\.colou?r\\s*}}");

    private final DocumentService<BaobabDocument> documents;
    private final ObjectMapper objectMapper;

    Letterheads(DocumentService<BaobabDocument> documents, ObjectMapper objectMapper) {
        this.documents = documents;
        this.objectMapper = objectMapper;
    }

    /** The letterhead named {@code chosen}, else the workspace's default, else none. */
    Parts resolve(String chosen) {
        String workspace = TenantContext.requireTenantId();
        return TenantContext.callAs(TenantContext.system(workspace), () -> {
            Optional<BaobabDocument> found = chosen == null || chosen.isBlank() ? Optional.empty()
                    : documents.getDocument(BaobabConstants.Resources.LETTERHEAD, chosen.trim());
            if (found.isEmpty()) {
                found = documents.getList(BaobabConstants.Resources.LETTERHEAD,
                        List.of(new FilterCriterion("is_default", SqlFilterOperator.EQ, true)), 1, 0).stream().findFirst();
            }
            return found.map(record -> parts(text(record, "header"), text(record, "footer"))).orElse(Parts.NONE);
        });
    }

    static Parts parts(String header, String footer) {
        String raw = header == null ? "" : header.trim();
        return new Parts(clean(header), clean(footer), raw.contains("<"));
    }

    /** Cleaned HTML; plain text with no tags prints one line each. */
    static String clean(String value) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) return "";
        if (text.length() > MAX_PART) text = text.substring(0, MAX_PART);
        if (!text.contains("<")) {
            return String.join("<br/>", text.lines().map(String::trim).filter(line -> !line.isEmpty()).limit(20).map(Entities::escape).toList());
        }
        // Images may be embedded or the logo placeholder, nothing fetched from elsewhere. The cleaner cannot check data:
        // sources, so each allowed one stands in as a numbered marker while it runs.
        Document fragment = Jsoup.parseBodyFragment(text);
        List<String> images = new java.util.ArrayList<>();
        for (var image : fragment.select("img")) {
            String source = image.attr("src").trim();
            if (LOGO.matcher(source).matches() || EMBEDDED.matcher(source).matches()) {
                image.attr("src", IMAGE_MARK + images.size());
                images.add(LOGO.matcher(source).matches() ? LOGO_PLACEHOLDER : source);
            } else {
                image.remove();
            }
        }
        String clean = Jsoup.clean(fragment.body().html(), "", ALLOWED, new Document.OutputSettings().prettyPrint(false));
        // Styles that fetch files from elsewhere are dropped: the PDF engine must not reach out while printing.
        clean = clean.replaceAll("(?i)url\\s*\\([^)]*\\)", "none");
        java.util.regex.Matcher marker = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(IMAGE_MARK) + "(\\d+)").matcher(clean);
        StringBuilder out = new StringBuilder();
        while (marker.find()) {
            int index = Integer.parseInt(marker.group(1));
            marker.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(index < images.size() ? images.get(index) : ""));
        }
        return marker.appendTail(out).toString();
    }

    /** The letterheads Baobab ships, keyed by {@code letterhead_key}. */
    List<Map<String, Object>> shipped() {
        try (var in = new ClassPathResource("baobab/print/letterheads.json").getInputStream()) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> seeds = objectMapper.readValue(in, List.class);
            return seeds;
        } catch (Exception unreadable) {
            log.warn("Baobab's letterheads could not be read: {}", unreadable.getMessage());
            return List.of();
        }
    }

    /**
     * Adds Baobab's letterheads to each workspace and updates copies nobody edited, as shipped print layouts are. A copy
     * changed in Desk is kept. The simple one becomes the default only where there is no default yet.
     */
    @Override
    public void run(ApplicationArguments args) {
        List<Map<String, Object>> seeds = shipped();
        if (seeds.isEmpty()) return;
        for (String tenant : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            TenantContext.runAs(new TenantExecution(tenant, BaobabSecurityService.ADMIN_EMAIL,
                    Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> seeds.forEach(seed -> upsert(seed, tenant)));
        }
    }

    private void upsert(Map<String, Object> seed, String tenant) {
        String key = String.valueOf(seed.get("letterhead_key"));
        try {
            Map<String, Object> payload = new java.util.LinkedHashMap<>(seed);
            String fingerprint = fingerprint(payload);
            payload.put(FINGERPRINT, fingerprint);
            Optional<BaobabDocument> existing = documents.getList(BaobabConstants.Resources.LETTERHEAD,
                    List.of(new FilterCriterion("letterhead_key", SqlFilterOperator.EQ, key)), 1, 0).stream().findFirst();
            if (existing.isEmpty()) {
                boolean wantsDefault = Boolean.TRUE.equals(payload.get("is_default"));
                payload.put("is_default", wantsDefault && documents.getList(BaobabConstants.Resources.LETTERHEAD,
                        List.of(new FilterCriterion("is_default", SqlFilterOperator.EQ, true)), 1, 0).isEmpty());
                GenericDocument letterhead = new GenericDocument();
                letterhead.setResourceType(BaobabConstants.Resources.LETTERHEAD);
                documents.hydrateDocument(BaobabConstants.Resources.LETTERHEAD, letterhead, payload);
                documents.insert(BaobabConstants.Resources.LETTERHEAD, letterhead);
                return;
            }
            BaobabDocument letterhead = documents.getDocument(BaobabConstants.Resources.LETTERHEAD, existing.get().getName()).orElse(existing.get());
            Object last = letterhead.fieldValue(FINGERPRINT);
            if (fingerprint.equals(last)) return;
            if (last != null && !fingerprint(documents.toDocumentMap(BaobabConstants.Resources.LETTERHEAD, letterhead)).equals(last)) {
                log.info("A newer letterhead {} ships, but workspace {} edited its copy; the edited one is kept", key, tenant);
                return;
            }
            payload.remove("is_default");
            documents.hydrateDocument(BaobabConstants.Resources.LETTERHEAD, letterhead, payload);
            documents.save(letterhead);
        } catch (RuntimeException failed) {
            log.warn("Letterhead {} could not be added for workspace {}: {}", key, tenant, failed.getMessage());
        }
    }

    private static final String FINGERPRINT = "shipped_fingerprint";

    private static String fingerprint(Map<String, Object> letterhead) {
        StringBuilder content = new StringBuilder();
        for (String field : List.of("title", "header", "footer")) {
            Object value = letterhead.get(field);
            content.append(field).append('=').append(value == null ? "" : value.toString().replace("\r\n", "\n")).append('\u0000');
        }
        return com.baobab.server.config.AppClientScriptBootstrapper.fingerprint(content.toString());
    }

    private static String text(BaobabDocument record, String field) {
        Object value = record.fieldValue(field);
        return value == null ? "" : String.valueOf(value);
    }
}
