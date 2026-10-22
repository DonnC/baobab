package com.baobab.server.config;

import com.baobab.core.utils.BaobabUpgradeMaintenance;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.nio.file.Path;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class UpgradeMaintenanceFilter extends OncePerRequestFilter {
    private static final String READINESS_PATH = "/actuator/health/readiness";
    private final Path workspaceRoot;
    @Autowired
    public UpgradeMaintenanceFilter(@Value("${baobab.bootstrap.workspaceRoot:}") String root) {
        this(Path.of(root).toAbsolutePath().normalize());
    }
    UpgradeMaintenanceFilter(Path root) { this.workspaceRoot = root; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean readiness = READINESS_PATH.equals(path) && ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()));
        if (BaobabUpgradeMaintenance.isActive(workspaceRoot) && !readiness) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader("Retry-After", "30");
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"upgrade_maintenance\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
