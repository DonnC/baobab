package com.baobab.server.portal;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.web.servlet.resource.ResourceTransformer;
import org.springframework.web.servlet.resource.ResourceTransformerChain;
import org.springframework.web.servlet.resource.TransformedResource;
import org.springframework.web.util.HtmlUtils;

@Configuration
public class PortalWebConfiguration implements WebMvcConfigurer {
    private final PortalRegistry registry;

    /** Where Desk is, as links in mail use it (baobab.notifications.site-url); empty means Desk beside the portal. */
    private final String deskUrl;

    public PortalWebConfiguration(PortalRegistry registry,
            @Value("${baobab.notifications.site-url:}") String deskUrl) {
        this.registry = registry;
        this.deskUrl = deskUrl == null ? "" : deskUrl.strip().replaceAll("/+$", "");
    }

    @Bean
    public SimpleUrlHandlerMapping portalRootRoutes() throws Exception {
        Map<String, Object> routes = new LinkedHashMap<>();
        for (var portal : registry.portals()) {
            ResourceHttpRequestHandler handler = new ResourceHttpRequestHandler();
            handler.setLocations(List.of(new FileSystemResource(portal.root().toString() + "/")));
            handler.setResourceResolvers(List.of(new SpaResolver(portal.root())));
            handler.setResourceTransformers(List.of(new PortalIndexTransformer(portal.prefix(), deskUrl)));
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
            @Value("${baobab.security.desk-content-security-policy:" + PortalCacheFilter.DESK_POLICY + "}")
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

    static final class PortalIndexTransformer implements ResourceTransformer {
        private final String prefix;
        private final String deskUrl;
        PortalIndexTransformer(String prefix, String deskUrl) { this.prefix = prefix; this.deskUrl = deskUrl; }

        @Override public Resource transform(HttpServletRequest request, Resource resource,
                ResourceTransformerChain chain) throws IOException {
            Resource resolved = chain.transform(request, resource);
            if (!"index.html".equals(resolved.getFilename())) return resolved;
            String context = request.getContextPath();
            String html;
            try (var stream = resolved.getInputStream()) {
                html = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
            String base = "<base href=\"" + HtmlUtils.htmlEscape(context + prefix + "/") + "\">";
            if (Pattern.compile("(?i)<base\\b[^>]*>").matcher(html).find()) {
                html = html.replaceFirst("(?i)<base\\b[^>]*>", Matcher.quoteReplacement(base));
            } else {
                html = html.replaceFirst("(?i)<head\\b[^>]*>", "$0" + Matcher.quoteReplacement(base));
            }
            // Where Desk is, so a portal links to records there without guessing ports: the site address when one
            // is set, otherwise Desk on this server.
            String desk = deskUrl.isEmpty() ? context + PortalRegistry.DESK_PREFIX : deskUrl;
            String meta = "<meta name=\"baobab-base-path\" content=\""
                    + HtmlUtils.htmlEscape(context) + "\">"
                    + "<meta name=\"baobab-desk-url\" content=\"" + HtmlUtils.htmlEscape(desk) + "\">";
            html = html.replaceFirst("(?i)<head\\b[^>]*>", "$0" + Matcher.quoteReplacement(meta));
            return new TransformedResource(resolved,
                    html.getBytes(StandardCharsets.UTF_8));
        }
    }

    static final class SpaResolver extends PathResourceResolver {
        private final Path root;
        SpaResolver(Path root) { this.root = root; }

        @Override protected Resource resolveResourceInternal(HttpServletRequest request, String path,
                List<? extends Resource> locations, ResourceResolverChain chain) {
            // PathResourceResolver rejects an empty request before calling getResource.
            return super.resolveResourceInternal(request, path.isBlank() ? "index.html" : path, locations, chain);
        }

        @Override protected Resource getResource(String path, Resource location) throws IOException {
            // Spring supplies a leading slash for exact mappings and some wildcard requests.
            if (path.startsWith("/")) path = path.substring(1);
            // Fail closed before SPA fallback, including encoded traversal and Windows separators.
            if (path.contains("%") || path.contains("\\") || path.startsWith("/")
                    || Arrays.stream(path.split("/")).anyMatch(part -> part.startsWith("."))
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
