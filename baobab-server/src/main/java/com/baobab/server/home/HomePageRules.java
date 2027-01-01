package com.baobab.server.home;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** What a home page may hold, and which parts of it need design rights. */
final class HomePageRules {
    private static final int MAX_BLOCKS = 60;
    private static final int MAX_LENGTH = 200_000;
    /** The address of a web page the home shows in place of its blocks. */
    static final String WEB_PAGE = "web_page";
    private static final List<String> PAGE_KEYS = List.of("name", "title", "blocks", "client_script", WEB_PAGE);
    private static final Pattern WEB_PAGE_ADDRESS = Pattern.compile("/[A-Za-z0-9/_-]{0,199}");
    private static final List<String> BLOCK_KEYS =
            List.of("id", "fieldname", "type", "label", "description", "width", "options", "settings", "hidden", "depends_on");
    /** Blocks that only show data or plain text. Any other type may hold HTML or scripts. */
    private static final Set<String> PLAIN_TYPES = Set.of("Text", "Spacer", "Number", "List", "Shortcut", "Links", "Apps", "MostUsed");
    /** Settings that open in the browser. */
    private static final Set<String> TARGETS = Set.of("target", "page");
    private static final Pattern FIELDNAME = Pattern.compile("[a-z][a-z0-9_]{0,99}");
    private static final Pattern SAFE_TARGET = Pattern.compile("(?i)(?:https?:|mailto:|tel:|[^:]*(?:[/?#].*)?$).*", Pattern.DOTALL);

    private HomePageRules() {
    }

    /** The page with only the parts it may have; refuses one that could not be shown. */
    static Map<String, Object> clean(Map<String, Object> page) {
        if (page == null || !(page.get("blocks") instanceof List<?> blocks)) {
            throw new BaobabValidationException("A home page needs a list of blocks.");
        }
        if (blocks.size() > MAX_BLOCKS) {
            throw new BaobabValidationException("A home page can have at most " + MAX_BLOCKS + " blocks.");
        }
        List<Map<String, Object>> kept = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Object item : blocks) {
            Map<String, Object> block = pick(item, BLOCK_KEYS);
            String fieldname = text(block.get("fieldname"));
            if (!FIELDNAME.matcher(fieldname).matches() || !names.add(fieldname)) {
                throw new BaobabValidationException("Each block needs its own name of small letters, digits and underscores: \"" + fieldname + "\".");
            }
            if (text(block.get("type")).isBlank()) {
                throw new BaobabValidationException("The block " + fieldname + " has no type.");
            }
            block.putIfAbsent("id", fieldname);
            requireSafeTargets(block.get("settings"));
            kept.add(block);
        }
        Map<String, Object> cleaned = pick(page, PAGE_KEYS);
        cleaned.put("blocks", kept);
        String webPage = text(cleaned.get(WEB_PAGE)).trim();
        if (webPage.isEmpty()) {
            cleaned.remove(WEB_PAGE);
        } else if (!WEB_PAGE_ADDRESS.matcher(webPage).matches()) {
            throw new BaobabValidationException("A home's web page is named by its address, such as /task/console: \"" + webPage + "\".");
        } else {
            cleaned.put(WEB_PAGE, webPage);
        }
        if (cleaned.toString().length() > MAX_LENGTH) {
            throw new BaobabValidationException("This home page is too large.");
        }
        return cleaned;
    }

    /**
     * Refuses HTML, scripts and conditions that are not already in one of {@code known}: people without design rights
     * may keep, move and remove what a designer wrote, but not write any.
     */
    static void requireNoNewCode(Map<String, Object> page, Collection<Map<String, Object>> known) {
        String script = text(page.get("client_script"));
        if (!script.isBlank() && known.stream().noneMatch(other -> script.equals(text(other.get("client_script"))))) {
            throw refused("a script");
        }
        String webPage = text(page.get(WEB_PAGE));
        if (!webPage.isBlank() && known.stream().noneMatch(other -> webPage.equals(text(other.get(WEB_PAGE))))) {
            throw refused("a web page");
        }
        List<Map<String, Object>> existing = known.stream().flatMap(other -> blocks(other).stream()).toList();
        for (Map<String, Object> block : blocks(page)) {
            String condition = text(block.get("depends_on"));
            if (!condition.isBlank() && existing.stream().noneMatch(other -> condition.equals(text(other.get("depends_on"))))) {
                throw refused("a condition");
            }
            if (!PLAIN_TYPES.contains(text(block.get("type"))) && existing.stream().noneMatch(other -> sameContent(block, other))) {
                throw refused("a block with HTML or code");
            }
        }
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> blocks(Map<String, Object> page) {
        return page.get("blocks") instanceof List<?> blocks ? (List<Map<String, Object>>) blocks : List.of();
    }

    static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static boolean sameContent(Map<String, Object> block, Map<String, Object> other) {
        return List.of("type", "options", "settings").stream().allMatch(key -> Objects.equals(block.get(key), other.get(key)));
    }

    /** Addresses open in the browser, so one that runs a script is refused wherever it is. */
    private static void requireSafeTargets(Object value) {
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, item) -> {
                if (TARGETS.contains(text(key)) && (!SAFE_TARGET.matcher(text(item).strip()).matches()
                        || text(item).chars().anyMatch(Character::isISOControl))) {
                    throw new BaobabValidationException("A link must open a page or a web address: " + item);
                }
                requireSafeTargets(item);
            });
        } else if (value instanceof List<?> list) {
            list.forEach(HomePageRules::requireSafeTargets);
        }
    }

    private static Map<String, Object> pick(Object source, List<String> keys) {
        if (!(source instanceof Map<?, ?> map)) {
            throw new BaobabValidationException("This is not a home page.");
        }
        Map<String, Object> picked = new LinkedHashMap<>();
        keys.stream().filter(key -> map.get(key) != null).forEach(key -> picked.put(key, map.get(key)));
        return picked;
    }

    private static BaobabPermissionDeniedException refused(String what) {
        return new BaobabPermissionDeniedException("Adding " + what + " needs design rights on this app.");
    }
}
