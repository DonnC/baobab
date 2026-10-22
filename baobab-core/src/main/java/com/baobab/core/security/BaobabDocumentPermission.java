package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonProperty;

public record BaobabDocumentPermission(
        @JsonProperty("access") boolean access,
        @JsonProperty("read") boolean read,
        @JsonProperty("create") boolean create,
        @JsonProperty("write") boolean write,
        @JsonProperty("delete") boolean delete,
        @JsonProperty("design") boolean design) {

    public boolean allows(String action) {
        if (action == null || action.isBlank()) {
            return false;
        }
        return switch (action.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "ACCESS" -> access;
            case "READ" -> read;
            case "CREATE" -> create;
            case "WRITE" -> write;
            case "DELETE" -> delete;
            case "DESIGN" -> design;
            default -> false;
        };
    }

    public static BaobabDocumentPermission none() {
        return new BaobabDocumentPermission(false, false, false, false, false, false);
    }

    public static BaobabDocumentPermission full() {
        return new BaobabDocumentPermission(true, true, true, true, true, true);
    }

    public BaobabDocumentPermission merge(BaobabDocumentPermission other) {
        if (other == null) {
            return this;
        }
        return new BaobabDocumentPermission(
                access || other.access,
                read || other.read,
                create || other.create,
                write || other.write,
                delete || other.delete,
                design || other.design);
    }
}
