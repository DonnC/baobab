package com.baobab.core.security;

import java.util.Map;

/**
 * Draws the pages of signing in to other applications. Register a bean in an app to replace Baobab's own pages, when
 * Branding's texts, images and styles are not enough.
 *
 * <p>{@code page} is {@code sign-in}, {@code password}, {@code consent}, {@code apps} or {@code message}. The model
 * holds what Baobab's own templates use, {@code branding} and {@code csrf} (the token's {@code name} and
 * {@code value}) among them. Every form must send the token back, and the fields Baobab's template sends. Use
 * {@code nonce} on style and script elements; the browser refuses others.</p>
 */
@FunctionalInterface
public interface BaobabSignInPages {

    /** The page's HTML. Escape what you take from the model. */
    String render(String page, Map<String, Object> model);
}
