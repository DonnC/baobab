package com.baobab.server.config;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.server.portal.PortalRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * An app turned off keeps its code loaded, so its own REST controllers and portals answer that it is off instead of
 * working. Baobab's generic document REST is closed through the permission checks, which refuse its documents.
 */
@Configuration
class TurnedOffAppGuard implements WebMvcConfigurer, HandlerInterceptor {

    private final PortalRegistry portals;
    private final BResourceRegistry registry;

    TurnedOffAppGuard(PortalRegistry portals, BResourceRegistry registry) {
        this.portals = portals;
        this.registry = registry;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!AppsTurnedOff.any()) return true;
        String path = request.getRequestURI();
        String documentType = documentType(path);
        if (documentType != null && AppsTurnedOff.document(documentType)) {
            AppsTurnedOff.current().apps().stream().filter(app -> documentOf(app, documentType)).findFirst()
                    .ifPresent(TurnedOffAppGuard::refuse);
        }
        if (handler instanceof HandlerMethod method) {
            Class<?> type = method.getBean() instanceof String ? method.getBeanType() : AopUtils.getTargetClass(method.getBean());
            AppsTurnedOff.appOfCode(type.getName()).ifPresent(TurnedOffAppGuard::refuse);
            return true;
        }
        for (PortalRegistry.Portal portal : portals.portals()) {
            if (AppsTurnedOff.app(portal.appId())
                    && (path.equals(portal.prefix()) || path.startsWith(portal.prefix() + "/"))) {
                refuse(portal.appId());
            }
        }
        return true;
    }

    /** Baobab's generic document routes name the type next: /api/document/X, /api/resource/X, /api/core/document/X. */
    static String documentType(String path) {
        for (String prefix : DOCUMENT_ROUTES) {
            if (path.startsWith(prefix)) {
                String rest = path.substring(prefix.length());
                int slash = rest.indexOf('/');
                String type = URLDecoder.decode(slash < 0 ? rest : rest.substring(0, slash), StandardCharsets.UTF_8);
                return type.isBlank() ? null : type;
            }
        }
        return null;
    }

    private static final List<String> DOCUMENT_ROUTES = List.of("/api/document/", "/api/resource/", "/api/core/document/");

    private boolean documentOf(String app, String documentType) {
        return registry.find(documentType).map(definition -> app.equalsIgnoreCase(definition.module())).orElse(false);
    }

    private static void refuse(String appId) {
        throw new BaobabPermissionDeniedException(AppsTurnedOff.refusal(appId));
    }
}
