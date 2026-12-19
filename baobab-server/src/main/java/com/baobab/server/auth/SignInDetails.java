package com.baobab.server.auth;

import java.util.Map;

/** What a sign-in brings besides the user name and password. */
public record SignInDetails(String tenant, Map<String, String> factors) {

    public SignInDetails {
        factors = factors == null ? Map.of() : Map.copyOf(factors);
    }

    @Override
    public String toString() {
        return "SignInDetails[tenant=" + tenant + "]";
    }
}
