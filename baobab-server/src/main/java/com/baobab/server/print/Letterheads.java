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
 * letterheads are not secret, and anyone who may print a record may print it with one. A workspace with no letterhead
 * gets Baobab's own at start, as its default.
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
            .removeProtocols("img", "src", "http", "https").addProtocols("img", "src", "data").preserveRelativeLinks(false);
    private static final String LOGO_MARK = "data:image/png;base64,BAOBABLOGO";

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
        // {logo} in an image's source survives cleaning as a marker, filled with the logo when printing.
        String clean = Jsoup.clean(text.replace("{logo}", LOGO_MARK), "", ALLOWED, new Document.OutputSettings().prettyPrint(false));
        // Styles that fetch files from elsewhere are dropped: the PDF engine must not reach out while printing.
        return clean.replaceAll("(?i)url\\s*\\([^)]*\\)", "none").replace(LOGO_MARK, "{logo}");
    }

    /** Baobab's own letterhead, given to a workspace that has none. */
    Map<String, Object> shipped() {
        try (var in = new ClassPathResource("baobab/print/default-letterhead.json").getInputStream()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> seed = objectMapper.readValue(in, Map.class);
            return seed;
        } catch (Exception unreadable) {
            log.warn("Baobab's letterhead could not be read: {}", unreadable.getMessage());
            return Map.of();
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        Map<String, Object> seed = shipped();
        if (seed.isEmpty()) return;
        for (String tenant : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            try {
                TenantContext.runAs(new TenantExecution(tenant, BaobabSecurityService.ADMIN_EMAIL,
                        Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> {
                    // Only a workspace with no letterhead at all gets it: one deleted or changed in Desk stays as it is.
                    if (!documents.getList(BaobabConstants.Resources.LETTERHEAD, List.of(), 1, 0).isEmpty()) return;
                    GenericDocument letterhead = new GenericDocument();
                    letterhead.setResourceType(BaobabConstants.Resources.LETTERHEAD);
                    Map<String, Object> payload = new java.util.LinkedHashMap<>(seed);
                    payload.put("is_default", true);
                    documents.hydrateDocument(BaobabConstants.Resources.LETTERHEAD, letterhead, payload);
                    documents.insert(BaobabConstants.Resources.LETTERHEAD, letterhead);
                });
            } catch (RuntimeException failed) {
                log.warn("Baobab's letterhead could not be added to workspace {}: {}", tenant, failed.getMessage());
            }
        }
    }

    private static String text(BaobabDocument record, String field) {
        Object value = record.fieldValue(field);
        return value == null ? "" : String.valueOf(value);
    }
}
