package com.baobab.server.portal;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;
import org.springframework.web.servlet.resource.ResourceResolverChain;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.HttpRequestHandler;
import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.nio.file.Path;

@Configuration
public class PortalWebConfiguration implements WebMvcConfigurer {
    private final PortalRegistry registry;

    /** Where Desk is, as links in mail use it (baobab.notifications.site-url); empty means Desk beside the portal. */
    private final String deskUrl;

    public PortalWebConfiguration(PortalRegistry registry,
            @org.springframework.beans.factory.annotation.Value("${baobab.notifications.site-url:}") String deskUrl) {
        this.registry = registry;
        this.deskUrl = deskUrl == null ? "" : deskUrl.strip().replaceAll("/+$", "");
    }

    @Bean
    public SimpleUrlHandlerMapping portalRootRoutes() throws Exception {
        java.util.Map<String, Object> routes = new java.util.LinkedHashMap<>();
        for (var portal : registry.portals()) {
            ResourceHttpRequestHandler handler = new ResourceHttpRequestHandler();
            handler.setLocations(java.util.List.of(new FileSystemResource(portal.root().toString() + "/")));
            handler.setResourceResolvers(java.util.List.of(new SpaResolver(portal.root())));
            handler.setResourceTransformers(java.util.List.of(new PortalIndexTransformer(portal.prefix(), deskUrl)));
            // PortalCacheFilter sets caching per file; the handler leaves the header alone.
            handler.afterPropertiesSet();
            HttpRequestHandler root = (request, response) -> {
                // ResourceHttpRequestHandler itself rejects an empty path before resolver invocation.
                request.setAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE, "index.html");
                handler.handleRequest(request, response);
            };
            routes.put(portal.prefix(), root);
            routes.put(portal.prefix() + "/", root);
        }
        return new SimpleUrlHandlerMapping(routes, 0);
    }

    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<PortalCacheFilter> portalCacheFilter(
            @org.springframework.beans.factory.annotation.Value("${baobab.security.desk-content-security-policy:" + PortalCacheFilter.DESK_POLICY + "}")
            String deskPolicy) {
        var registration = new org.springframework.boot.web.servlet.FilterRegistrationBean<>(new PortalCacheFilter(registry, deskPolicy));
        registration.setName("portalCacheFilter");
        return registration;
    }

    @Override public void addResourceHandlers(ResourceHandlerRegistry handlers) {
        for (var portal : registry.portals()) {
            String location = portal.root().toUri().toString();
            if (!location.endsWith("/")) location += "/";
            handlers.addResourceHandler(portal.prefix() + "/**")
                    .addResourceLocations(location)
                    .resourceChain(false)
                    .addResolver(new SpaResolver(portal.root()))
                    .addTransformer(new PortalIndexTransformer(portal.prefix(), deskUrl));
        }
    }

    static final class PortalIndexTransformer implements org.springframework.web.servlet.resource.ResourceTransformer {
        private final String prefix;
        private final String deskUrl;
        PortalIndexTransformer(String prefix, String deskUrl) { this.prefix = prefix; this.deskUrl = deskUrl; }

        @Override public Resource transform(HttpServletRequest request, Resource resource,
                org.springframework.web.servlet.resource.ResourceTransformerChain chain) throws IOException {
            Resource resolved = chain.transform(request, resource);
            if (!"index.html".equals(resolved.getFilename())) return resolved;
            String context = request.getContextPath();
            String html;
            try (var stream = resolved.getInputStream()) {
                html = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            String base = "<base href=\"" + org.springframework.web.util.HtmlUtils.htmlEscape(context + prefix + "/") + "\">";
            if (java.util.regex.Pattern.compile("(?i)<base\\b[^>]*>").matcher(html).find()) {
                html = html.replaceFirst("(?i)<base\\b[^>]*>", java.util.regex.Matcher.quoteReplacement(base));
            } else {
                html = html.replaceFirst("(?i)<head\\b[^>]*>", "$0" + java.util.regex.Matcher.quoteReplacement(base));
            }
            // Where Desk is, so a portal links to records there without guessing ports: the site address when one
            // is set, otherwise Desk on this server.
            String desk = deskUrl.isEmpty() ? context + PortalRegistry.DESK_PREFIX : deskUrl;
            String meta = "<meta name=\"baobab-base-path\" content=\""
                    + org.springframework.web.util.HtmlUtils.htmlEscape(context) + "\">"
                    + "<meta name=\"baobab-desk-url\" content=\"" + org.springframework.web.util.HtmlUtils.htmlEscape(desk) + "\">";
            html = html.replaceFirst("(?i)<head\\b[^>]*>", "$0" + java.util.regex.Matcher.quoteReplacement(meta));
            return new org.springframework.web.servlet.resource.TransformedResource(resolved,
                    html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    static final class SpaResolver extends PathResourceResolver {
        private final Path root;
        SpaResolver(Path root) { this.root = root; }

        @Override protected Resource resolveResourceInternal(HttpServletRequest request, String path,
                java.util.List<? extends Resource> locations, ResourceResolverChain chain) {
            // PathResourceResolver rejects an empty request before calling getResource.
            return super.resolveResourceInternal(request, path.isBlank() ? "index.html" : path, locations, chain);
        }

        @Override protected Resource getResource(String path, Resource location) throws IOException {
            // Spring supplies a leading slash for exact mappings and some wildcard requests.
            if (path.startsWith("/")) path = path.substring(1);
            // Fail closed before SPA fallback, including encoded traversal and Windows separators.
            if (path.contains("%") || path.contains("\\") || path.startsWith("/")
                    || java.util.Arrays.stream(path.split("/")).anyMatch(part -> part.startsWith("."))
                    || path.endsWith(".map") || path.endsWith(".pem") || path.endsWith(".key")) return null;
            Resource asset = super.getResource(path, location);
            if (asset != null) {
                Path real = asset.getFile().toPath().toRealPath();
                return real.startsWith(root) ? asset : null;
            }
            String leaf = path.substring(path.lastIndexOf('/') + 1);
            // Missing JS/CSS/images must be 404, never HTML with a successful status.
            if (leaf.contains(".")) return null;
            Resource index = super.getResource("index.html", location);
            return index != null && index.getFile().toPath().toRealPath().startsWith(root) ? index : null;
        }
    }
}
