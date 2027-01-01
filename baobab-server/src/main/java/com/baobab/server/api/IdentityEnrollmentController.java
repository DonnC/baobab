package com.baobab.server.api;

import com.baobab.core.exception.*;
import com.baobab.core.security.*;
import com.baobab.core.audit.*;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.auth.*;
import com.baobab.server.auth.PasswordResets;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Public enrollment is opt-in. Providers own proof requirements and supported verification methods. */
@RestController
@RequestMapping("/api/auth")
public class IdentityEnrollmentController {
    private final BaobabAuthenticationGateway gateway;
    private final BaobabIdentityManager identities;
    private final LoginRateLimiter limits;
    private final Environment env;
    private final BaobabJsonUtils json;
    private final PasswordResets resets;
    public IdentityEnrollmentController(BaobabAuthenticationGateway gateway,BaobabIdentityManager identities,
            LoginRateLimiter limits,Environment env,BaobabJsonUtils json,PasswordResets resets) {
        this.gateway=gateway; this.identities=identities; this.limits=limits; this.env=env; this.json=json; this.resets=resets;
    }
    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody BaobabRegistrationRequest request) {
        AuditExecutionContext.action(AuditFields.AUTH_REGISTER,AuditCategory.SECURITY);
        if(!env.getProperty("baobab.security.registration.enabled",Boolean.class,false))
            throw new BaobabPermissionDeniedException("Public registration is disabled");
        String tenant=TenantContext.requireTenantId();
        if(!tenant.equals(request.tenantId()) || !tenant.equals(env.getProperty("baobab.security.registration.tenant","default")))
            throw new BaobabPermissionDeniedException("Registration is not available for this tenant");
        if(request.email()==null || !request.email().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) throw new BaobabValidationException("A valid email is required");
        var decision=limits.verification(tenant,request.email());
        if(!decision.allowed()) return ResponseEntity.status(429).header("Retry-After",Long.toString(decision.retryAfterSeconds())).build();
        json.writeBounded(request.additionalData(),16384);
        var user=TenantContext.callAs(TenantContext.system(tenant),()->identities.register(request));
        return ResponseEntity.status(201).header("Cache-Control","no-store").body(Map.of("id",user.getId(),"email",user.getEmail()));
    }
    /**
     * Emails a one-time reset link when the address is an enabled account with a Baobab password. Answers 202 either
     * way, so it never tells whether an account exists.
     */
    @PostMapping("/password/forgot")
    public ResponseEntity<Void> forgotPassword(@RequestBody Map<String, String> body, HttpServletRequest request) {
        AuditExecutionContext.action(AuditFields.AUTH_PASSWORD_RESET, AuditCategory.SECURITY);
        String tenant = TenantContext.requireTenantId();
        String email = body.getOrDefault("email", "").trim();
        if (email.isEmpty() || email.length() > 254) throw new BaobabValidationException("Enter your email address.");
        var byAddress = limits.address(request.getRemoteAddr());
        var byAccount = limits.verification(tenant, email);
        if (!byAddress.allowed() || !byAccount.allowed()) {
            return ResponseEntity.status(429).header("Retry-After",
                    Long.toString(Math.max(byAddress.retryAfterSeconds(), byAccount.retryAfterSeconds()))).build();
        }
        resets.start(tenant, email, request.getScheme() + "://" + request.getServerName()
                + (request.getServerPort() == 80 || request.getServerPort() == 443 ? "" : ":" + request.getServerPort()));
        return ResponseEntity.accepted().header("Cache-Control", "no-store").build();
    }

    /** Sets a new password with the token from a reset link; ends the person's other sessions. */
    @PostMapping("/password/reset")
    public ResponseEntity<Void> resetPassword(@RequestBody Map<String, String> body, HttpServletRequest request) {
        AuditExecutionContext.action(AuditFields.AUTH_PASSWORD_RESET, AuditCategory.SECURITY);
        var decision = limits.address(request.getRemoteAddr());
        if (!decision.allowed()) return ResponseEntity.status(429).header("Retry-After", Long.toString(decision.retryAfterSeconds())).build();
        String token = body.getOrDefault("token", "");
        String password = body.getOrDefault("password", "");
        if (token.isBlank() || token.length() > 200) throw new BaobabValidationException("This reset link is not valid any more. Ask for a new one.");
        resets.finish(TenantContext.requireTenantId(), token, password);
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }

    @PostMapping("/verification/start")
    public BaobabVerificationResult start(@RequestBody BaobabVerificationRequest request) { check(request); return gateway.current().beginVerification(request); }
    @PostMapping("/verification/complete")
    public BaobabVerificationResult verify(@RequestBody BaobabVerificationRequest request) { check(request); return gateway.current().verify(request); }
    private void check(BaobabVerificationRequest request) {
        AuditExecutionContext.action(AuditFields.AUTH_VERIFICATION,AuditCategory.SECURITY);
        if(!TenantContext.requireTenantId().equals(request.tenantId()) || request.username()==null || request.username().isBlank() || request.username().length()>254)
            throw new BaobabValidationException("Invalid verification identity");
        json.writeBounded(request.answers(),8192);
        if(!limits.verification(request.tenantId(),request.username()).allowed()) throw new BaobabPermissionDeniedException("Verification attempt limit reached");
    }
}
