package com.baobab.server.sso;

import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.Set;

/** The client id and the secret are Baobab's to give. */
@Component
class ConnectedAppFieldPolicy implements BaobabFieldPolicy {

    @Override
    public boolean requiresFullRecord() {
        return false;
    }

    @Override
    public Set<String> protectedFields(String documentType) {
        return BaobabConstants.Resources.CONNECTED_APP.equals(documentType) ? Set.of("client_id", "client_secret_hash", "previous_secret_hash", "previous_secret_until") : Set.of();
    }
}
