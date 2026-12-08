package com.baobab.server.auth;

import com.baobab.core.security.*;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.baobab.core.security.BaobabUserFields.*;

@Component
public class UserIdentityFieldPolicy implements BaobabFieldPolicy {
    @Override public boolean requiresFullRecord() { return false; }
    @Override public Set<String> hiddenFields(String type) { return "User".equals(type) ? Set.of(PROVIDER_DATA) : Set.of(); }
    @Override public Set<String> protectedFields(String type) {
        return "User".equals(type)?Set.of(IDENTITY_SOURCE,EXTERNAL_ID,PROVIDER_DATA,LAST_SYNC_AT,"client_secret_hash","client_secret_rotated_at","client_last_used_at"):Set.of();
    }
    @Override public void beforeResponse(String type,Map<String,Object> row) {
        if("User".equals(type)) row.remove(PROVIDER_DATA);
    }
}
