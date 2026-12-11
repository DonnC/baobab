package com.baobab.core.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.utils.BaobabJsonUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Desk paths for notification links. A notification about a document links to its form by default; these give the
 * other places Desk can open: a filtered list, a Desk page, or any framework record such as a background job.
 */
public final class DeskLinks {
    private static final String APP = "/desk/app/";

    private DeskLinks() {
    }

    /** The document's form. */
    public static String document(String documentType, String name) {
        return APP + segment(documentType) + "/" + segment(name);
    }

    public static String document(BaobabDocument document) {
        String type = document.getResourceType() != null ? document.getResourceType() : document.getClass().getSimpleName();
        return document(type, document.getName());
    }

    /** The document type's list. */
    public static String list(String documentType) {
        return APP + segment(documentType);
    }

    /** The list filtered to fields equal to the given values, such as {@code Map.of("status", "Open")}. */
    public static String list(String documentType, Map<String, ?> equals) {
        if (equals == null || equals.isEmpty()) return list(documentType);
        List<List<Object>> filters = new ArrayList<>();
        equals.forEach((field, value) -> filters.add(List.of(field, "=", value == null ? "" : value.toString())));
        return list(documentType) + "?filters=" + URLEncoder.encode(BaobabJsonUtils.toJson(filters), StandardCharsets.UTF_8);
    }

    /** A new record of the type. */
    public static String newDocument(String documentType) {
        return APP + segment(documentType) + "/new";
    }

    /** Any Desk page, given its path under {@code /desk/}, such as {@code automation}. */
    public static String page(String path) {
        String clean = path == null ? "" : path.trim().replaceAll("^/+", "");
        if (clean.startsWith("desk/")) clean = clean.substring("desk/".length());
        return "/desk/" + clean;
    }

    /**
     * True for links a notification may carry: a path on this site or an http(s) address. Anything else, such as
     * {@code javascript:} or a protocol-relative {@code //host}, is refused.
     */
    public static boolean allowed(String link) {
        if (link == null || link.isBlank()) return true;
        String value = link.trim();
        if (value.startsWith("/")) return !value.startsWith("//") && !value.startsWith("/\\");
        String lower = value.toLowerCase();
        return (lower.startsWith("https://") || lower.startsWith("http://")) && value.length() > lower.indexOf("://") + 3;
    }

    private static String segment(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
