package com.baobab.core.document;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/** An application people sign in to with their Baobab account. Its name is its client id. */
public class ConnectedApp extends _ConnectedApp {

    public static final String SERVER = "Server";
    public static final String BROWSER = "Browser or mobile";

    /** A browser or mobile app: anyone can read its code, so it has no secret. */
    public boolean publicClient() {
        return BROWSER.equals(getAppType());
    }

    /**
     * The user a Server app acts as when it calls Baobab for itself (the client credentials grant), or null. Its
     * permissions, record limits and Activity apply to those calls, as for a person.
     */
    public String serviceUser() {
        return getServiceUser() == null ? null : getServiceUser().toString();
    }

    /** The previous secret's hash while it still works, otherwise null. */
    public String previousSecretInUse(Instant now) {
        String until = getPreviousSecretUntil();
        if (getPreviousSecretHash() == null || until == null) return null;
        try {
            return now.isBefore(Instant.parse(until)) ? getPreviousSecretHash() : null;
        } catch (DateTimeParseException unreadable) {
            return null;
        }
    }

    /** Where Baobab posts a signed sign-out notice (OpenID back-channel logout), or null. */
    public String signOutNoticeAddress() {
        String address = getBackchannelLogoutUri();
        return address == null || address.isBlank() ? null : address.trim();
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

    /** The document types its API tokens may reach, within the person's rights; empty for every type they may use. */
    public List<String> documentTypes() {
        Object value = getData().get("document_types");
        return value instanceof Iterable<?> items ? lines(String.join("\n", toText(items))) : lines(value == null ? null : value.toString());
    }

    private static List<String> toText(Iterable<?> items) {
        List<String> texts = new ArrayList<>();
        items.forEach(item -> texts.add(String.valueOf(item)));
        return texts;
    }

    private static List<String> lines(String text) {
        return text == null ? List.of() : text.lines().map(String::trim).filter(line -> !line.isEmpty()).distinct().toList();
    }
}
