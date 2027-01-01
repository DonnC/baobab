package com.baobab.server.secrets;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * Takes a value typed into a Secret field and returns an encrypted token for the form to hold until the record is
 * saved. Nothing is stored here: the token only opens for the same user, workspace, document type and field, within
 * {@link #LIFETIME}.
 */
@RestController
@RequestMapping("/api/secrets")
public class SecretStagingController {
    static final Duration LIFETIME = Duration.ofMinutes(15);
    static final int MAX_LENGTH = 4096;

    private final BaobabSecrets secrets;
    private final SecretFields fields;
    private final BaobabSecurityService security;
    private final BaobabFieldPolicies policies;

    public SecretStagingController(BaobabSecrets secrets, SecretFields fields, BaobabSecurityService security, BaobabFieldPolicies policies) {
        this.secrets = secrets;
        this.fields = fields;
        this.security = security;
        this.policies = policies;
    }

    public record StageRequest(String documentType, String field, String value) {
        @Override public String toString() { return "StageRequest[" + documentType + "." + field + ", value=REDACTED]"; }
    }

    @PostMapping("/stage")
    public ResponseEntity<Map<String, String>> stage(@RequestBody StageRequest request) {
        AuditExecutionContext.action(AuditFields.SECRET_STAGE, AuditCategory.SECURITY);
        if (request == null || request.documentType() == null || request.field() == null) {
            throw new BaobabValidationException("documentType and field are required");
        }
        if (!security.hasDocumentPermission(request.documentType(), "CREATE") && !security.hasDocumentPermission(request.documentType(), "WRITE")) {
            throw new BaobabPermissionDeniedException("You cannot change " + request.documentType());
        }
        fields.requireSecret(request.documentType(), request.field());
        String top = request.field().contains(".") ? request.field().substring(0, request.field().indexOf('.')) : request.field();
        if (policies.protectedFields(request.documentType()).contains(top)) {
            throw new BaobabPermissionDeniedException("You cannot change " + request.field());
        }
        String value = request.value();
        if (value == null || value.isEmpty()) throw new BaobabValidationException("Type a value to store");
        if (value.length() > MAX_LENGTH) throw new BaobabValidationException("A secret can be at most " + MAX_LENGTH + " characters");
        String token = secrets.stage(value, TenantContext.requireTenantId(), TenantContext.requireCurrent().userId(),
                request.documentType(), request.field(), LIFETIME);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("ref", token));
    }
}
