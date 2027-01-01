package com.baobab.core.notification;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The simple template syntax: {@code {{ doc.subject }}}, {@code {{ data.amount }}}, {@code {{ recipient.full_name }}}.
 * A dotted path walks maps; a missing value renders as nothing. In HTML, values are escaped. There is no logic.
 */
public final class SimpleTemplate {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*)\\s*}}");

    private SimpleTemplate() {
    }

    public static String render(String template, Map<String, ?> context, boolean html) {
        if (template == null || template.indexOf("{{") < 0) return template;
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            Object value = lookup(context, matcher.group(1));
            String text = value == null ? "" : value.toString();
            matcher.appendReplacement(out, Matcher.quoteReplacement(html ? escape(text) : text));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** The paths of every {@code {{ path }}} placeholder in a template, in order, such as {@code doc.name}. */
    public static List<String> placeholders(String template) {
        List<String> paths = new ArrayList<>();
        if (template == null || template.indexOf("{{") < 0) return paths;
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) paths.add(matcher.group(1));
        return paths;
    }

    @SuppressWarnings("unchecked")
    private static Object lookup(Map<String, ?> context, String path) {
        Object current = context;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) return null;
            current = ((Map<String, ?>) map).get(part);
        }
        return current;
    }

    public static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Rich text editors save each space as {@code &nbsp;}, which stops {@code {{ doc.field }}} from matching and text
     * from wrapping. A single one becomes a space again; a run of them is kept, since it was meant.
     */
    public static String ordinarySpaces(String html) {
        if (html == null || !html.contains("&nbsp;")) return html;
        return html.replaceAll("(?<!&nbsp;)&nbsp;(?!&nbsp;)", " ");
    }

    /** Plain text from simple HTML: breaks become new lines and tags are dropped. */
    public static String plainText(String html) {
        if (html == null) return null;
        String text = html.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>\\s*", "\n").replaceAll("<[^>]+>", "");
        return text.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&").replaceAll("\n{3,}", "\n\n").trim();
    }
}
