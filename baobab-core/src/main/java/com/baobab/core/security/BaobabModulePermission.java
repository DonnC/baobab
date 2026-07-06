package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonProperty;

public record BaobabModulePermission(
        @JsonProperty("access") boolean access,
        @JsonProperty("design") boolean design) {

    public static BaobabModulePermission none() {
        return new BaobabModulePermission(false, false);
    }

    public static BaobabModulePermission full() {
        return new BaobabModulePermission(true, true);
    }

    public BaobabModulePermission merge(BaobabModulePermission other) {
        if (other == null) {
            return this;
        }
        return new BaobabModulePermission(access || other.access, design || other.design);
    }
}
