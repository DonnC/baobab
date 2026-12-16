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
import java.util.Map;
import java.util.TreeSet;

/** Writes a page in the workspace's own look, with headers that let it run nothing and be framed by no one. */
@RequiredArgsConstructor
class SsoPageWriter {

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
        look.replaceAll((key, value) -> key.toLowerCase(java.util.Locale.ROOT).endsWith("url") ? local(base, value) : value);
        look.put("styles", branding.signInStyles(tenant));
        Map<String, Object> model = new LinkedHashMap<>(values);
        model.put("branding", look);
        model.put("base", base);
        model.put("nonce", nonce());
        if (app != null) {
            Map<String, Object> shown = new LinkedHashMap<>();
            shown.put("name", app.getAppName());
            shown.put("client_id", app.getClientId());
            shown.put("logo", TenantContext.callAs(TenantContext.system(tenant), () -> local(base, branding.publicUrl(app.getLogo()))));
            model.put("app", shown);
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
        return address instanceof String text && text.startsWith("/") && !text.startsWith("//") ? base + text : address;
    }

    private static String nonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
