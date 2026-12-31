package com.baobab.core.cache;

import com.baobab.core.utils.BaobabJsonUtils;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Keeps a bean method's result in the shared cache {@code Baobab.cache(name)}, so every server reuses it: the method
 * runs once on a miss for the whole site, even when many requests ask at once, and the others wait for that answer.
 *
 * <pre>{@code
 * @BaobabCached(name = "billing.rates", ttl = 600)
 * public Rates rates(String from, String to) { return bank.fetchRates(from, to); }
 *
 * @BaobabCached(name = "task.my-summary", ttl = 120, scope = BaobabCached.Scope.USER)
 * public List<ProjectLine> mySummary() { ... }
 *
 * // After a change makes an answer wrong:
 * Baobab.cache("billing.rates").evict(BaobabCached.Key.of("USD", "ZWG"));
 * Baobab.cache("billing.rates").clear();
 * }</pre>
 *
 * <p>The entry's key is the method's arguments ({@link Key#of(Object...)}), so give each cached method its own name.
 * Everything {@code Baobab.cache(name)} says applies: the result is kept as JSON (records, lists, maps of plain values),
 * a {@code null} result is not kept, every entry expires (capped by the site), and a result larger than the size cap is
 * not kept. The cache sits inside the method's own checks ({@code @PreAuthorize}, {@code @BaobabCan}), so a cached
 * answer only reaches a caller they let through. A method that returns nothing cannot be cached. Calls from inside the same bean skip the cache, as with
 * any Spring proxy.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface BaobabCached {

    /** The cache's name: start with your app, such as {@code billing.rates}. */
    String name();

    /** How long a result is kept, in seconds (default 600: 10 minutes). */
    long ttl() default 600;

    /** Whose results are kept apart. */
    Scope scope() default Scope.WORKSPACE;

    enum Scope {
        /** One set of results per workspace (the default). */
        WORKSPACE,
        /** One set per signed-in person, for results that depend on who asks. */
        USER,
        /** One set for the whole site, for results that do not depend on the workspace. */
        SITE
    }

    /** The cache key of a call, for {@code evict}. */
    final class Key {
        private Key() {
        }

        /**
         * The cache key a call with these arguments uses: the arguments as JSON (such as {@code ["USD","ZWG"]}, or
         * {@code []} for none), or a SHA-256 of it when longer than 200 characters.
         */
        public static String of(Object... arguments) {
            String json = BaobabJsonUtils.toJson(arguments == null ? new Object[0] : Arrays.asList(arguments));
            if (json.length() <= 200) return json;
            try {
                return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }
}
