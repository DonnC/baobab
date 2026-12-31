package com.baobab.core.shared;

import com.baobab.core.exception.BaobabValidationException;
import java.util.regex.Pattern;

/**
 * Keys in the shared store: {@code <workspace or "site">:<kind>:<name>:<key>}. The scope, kind and name are checked
 * names, so one cache or lock can never reach into another; the key itself may hold any text.
 */
public final class SharedKeys {

    /** The scope of values shared by every workspace of the site. */
    public static final String SITE = "site";

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    private static final int MAX_KEY = 400;

    private SharedKeys() {
    }

    /** The prefix of every key of one kind and name in a scope, ending in {@code ':'}. */
    public static String prefix(String scope, String kind, String name) {
        return checked(scope, "scope") + ':' + checked(kind, "kind") + ':' + checked(name, "name") + ':';
    }

    public static String of(String scope, String kind, String name, String key) {
        if (key == null || key.isEmpty() || key.length() > MAX_KEY) {
            throw new BaobabValidationException("A shared key needs between 1 and " + MAX_KEY + " characters.");
        }
        return prefix(scope, kind, name) + key;
    }

    /** Checks a name used for a cache, lock or other shared part: letters, digits, dots, dashes and underscores. */
    public static String checked(String name, String what) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new BaobabValidationException("The " + what + " \"" + name + "\" may only use letters, digits, dots, "
                    + "dashes and underscores, starting with a letter or digit, up to 100 characters.");
        }
        return name;
    }
}
