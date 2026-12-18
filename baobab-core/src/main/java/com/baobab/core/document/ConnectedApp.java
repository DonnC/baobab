package com.baobab.core.document;

import java.util.List;

/** An application people sign in to with their Baobab account. Its name is its client id. */
public class ConnectedApp extends _ConnectedApp {

    public static final String SERVER = "Server";
    public static final String BROWSER = "Browser or mobile";

    /** A browser or mobile app: anyone can read its code, so it has no secret. */
    public boolean publicClient() {
        return BROWSER.equals(getAppType());
    }

    public List<String> returnAddresses() {
        return lines(getRedirectUris());
    }

    public List<String> signOutAddresses() {
        return lines(getLogoutUris());
    }

    /** What the app may ask for, besides who the person is. */
    public List<String> allowedScopes() {
        Object value = getData().get("scopes");
        return value instanceof Iterable<?> items ? lines(String.join("\n", toText(items))) : lines(value == null ? null : value.toString());
    }

    private static List<String> toText(Iterable<?> items) {
        List<String> texts = new java.util.ArrayList<>();
        items.forEach(item -> texts.add(String.valueOf(item)));
        return texts;
    }

    private static List<String> lines(String text) {
        return text == null ? List.of() : text.lines().map(String::trim).filter(line -> !line.isEmpty()).distinct().toList();
    }
}
