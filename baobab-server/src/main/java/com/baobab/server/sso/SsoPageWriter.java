package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabSignInPages;
import com.baobab.core.security.TenantContext;
import com.baobab.server.branding.BrandingService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Writes a page in the workspace's own look, with headers that let it run nothing and be framed by no one. */
@RequiredArgsConstructor
class SsoPageWriter {

    private static final Pattern UNSAFE = Pattern.compile("[\\x00-\\x20\"'()<>\\\\]");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final BaobabSignInPages pages;
    private final BrandingService branding;
    private final ObjectMapper mapper;

    void message(HttpServletRequest request, HttpServletResponse response, String tenant, ConnectedApp app, int status,
            String title, String text) throws IOException {
        write(request, response, tenant, app, status, "message", Map.of("title", title, "text", text));
    }

    void write(HttpServletRequest request, HttpServletResponse response, String tenant, ConnectedApp app, int status,
            String page, Map<String, Object> values) throws IOException {
        String base = request.getContextPath();
        Map<String, Object> look = mapper.convertValue(branding.resolve(tenant), new TypeReference<LinkedHashMap<String, Object>>() { });
        look.replaceAll((key, value) -> key.toLowerCase(Locale.ROOT).endsWith("url") ? local(base, value) : value);
        look.put("styles", branding.signInStyles(tenant));
        look.put("initial", initial(look.get("productName")));
        look.put("onBrandColor", readableOn(look.get("brandColor")));
        Map<String, Object> model = new LinkedHashMap<>(values);
        model.put("branding", look);
        model.put("base", base);
        model.put("nonce", nonce());
        if (app != null) {
            model.put("app", shown(request, tenant, app));
        }
        if (values.get("username") instanceof String username) {
            model.put("initial", initial(username));
        }
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token) {
            model.put("csrf", Map.of("name", token.getParameterName(), "value", token.getToken()));
        }
        String html = pages.render(page, model);
        response.setStatus(status);
        response.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'nonce-" + model.get("nonce")
                + "'; img-src 'self' https: data:; base-uri 'none'; frame-ancestors 'none'; form-action 'self'" + origins(app));
        response.setHeader("Referrer-Policy", "same-origin");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.TEXT_HTML_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(html);
    }

    /** What pages show of an application. */
    Map<String, Object> shown(HttpServletRequest request, String tenant, ConnectedApp app) {
        Map<String, Object> shown = new LinkedHashMap<>();
        shown.put("name", app.getAppName());
        shown.put("client_id", app.getClientId());
        shown.put("initial", initial(app.getAppName()));
        shown.put("logo", TenantContext.callAs(TenantContext.system(tenant),
                () -> local(request.getContextPath(), branding.publicUrl(app.getLogo()))));
        return shown;
    }

    private static String initial(Object name) {
        return name instanceof String text && !text.isBlank()
                ? Character.toString(text.strip().codePointAt(0)).toUpperCase(Locale.ROOT) : "";
    }

    /** Black or white, whichever reads better on a #rrggbb colour. */
    private static String readableOn(Object colour) {
        if (!(colour instanceof String hex) || !hex.matches("#[0-9A-Fa-f]{6}")) return "#ffffff";
        double light = 0;
        double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double part = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            light += weights[i] * (part <= 0.04045 ? part / 12.92 : Math.pow((part + 0.055) / 1.055, 2.4));
        }
        // White text is kept wherever it has at least the 3:1 that large bold text needs.
        return 1.05 / (light + 0.05) >= 3 ? "#ffffff" : "#111113";
    }

    /** Browsers apply form-action to where a form's answer redirects, which ends at the application. */
    private static String origins(ConnectedApp app) {
        TreeSet<String> origins = new TreeSet<>();
        if (app != null) {
            app.returnAddresses().forEach(address -> {
                URI uri = URI.create(address);
                origins.add(uri.getHost() == null ? uri.getScheme() + ":" : uri.getScheme() + "://" + uri.getRawAuthority());
            });
        }
        return origins.isEmpty() ? "" : " " + String.join(" ", origins);
    }

    private static Object local(String base, Object address) {
        if (!(address instanceof String text)) return address;
        // A style sheet takes the address as it is, so nothing in it may end the text it stands in.
        String safe = UNSAFE.matcher(text).replaceAll(found -> "%%%02X".formatted((int) found.group().charAt(0)));
        return safe.startsWith("/") && !safe.startsWith("//") ? base + safe : safe;
    }

    private static String nonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
