package com.baobab.core.utils;

import java.util.Optional;
import java.util.UUID;

public final class BaobabUuidUtils {

    private BaobabUuidUtils() {
    }

    public static Optional<UUID> parseUuid(Object value) {
        if (value == null) {
            return Optional.empty();
        }
        if (value instanceof UUID uuid) {
            return Optional.of(uuid);
        }
        try {
            return Optional.of(UUID.fromString(value.toString()));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
