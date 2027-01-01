package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.SimpleTemplate;
import com.baobab.server.template.SandboxedTemplates;
import freemarker.template.Configuration;
import freemarker.template.Template;
import java.util.Set;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Renders notification subjects and bodies. {@code simple} fills {@code {{ path }}} placeholders. {@code freemarker}
 * runs a sandboxed FreeMarker template: no class instantiation, no Java API access, no includes, values that are maps,
 * lists, text, numbers and true/false only, HTML auto-escaped in bodies, and output capped.
 */
@Component
public class NotificationRenderer {
    public static final String SIMPLE = "simple";
    public static final String FREEMARKER = "freemarker";
    private static final int MAX_OUTPUT = 200_000;
    private static final int MAX_CACHED = 500;

    private final Configuration html = configuration(true);
    private final Configuration plain = configuration(false);
    private final Map<String, Template> compiled = new ConcurrentHashMap<>();

    /** Text content from a template; {@code html} escapes values for an HTML body. */
    public String render(String engine, String source, Map<String, Object> context, boolean asHtml) {
        if (source == null || source.isEmpty()) return source;
        if (asHtml) source = SimpleTemplate.ordinarySpaces(source);
        if (!FREEMARKER.equals(engine)) return SimpleTemplate.render(source, context, asHtml);
        Template template = compile(source, asHtml);
        Writer out = new CappedWriter();
        try {
            template.process(model(context), out);
        } catch (Exception failed) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.REJECTED,
                    "The FreeMarker template failed: " + firstLine(failed.getMessage()), failed);
        }
        return out.toString();
    }

    /** What a notification's placeholders may start with. */
    public static final Set<String> ROOTS = Set.of("doc", "data", "recipient", "event", "link");

    /**
     * Checks a template without running it: a FreeMarker template compiles, and every {@code {{ ... }}} placeholder
     * starts with one of {@link #ROOTS}. A placeholder such as {@code {{ name }}} would always print nothing, so it is
     * refused with the form that works: {@code {{ doc.name }}}.
     */
    public void check(String engine, String source, boolean asHtml) {
        if (source == null || source.isEmpty()) return;
        if (FREEMARKER.equals(engine)) {
            compile(source, asHtml);
            return;
        }
        for (String path : SimpleTemplate.placeholders(source)) {
            String root = path.split("\\.", 2)[0];
            if (ROOTS.contains(root)) continue;
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "{{ " + path + " }} would always be empty. Placeholders start with doc. (the record), data. (values the"
                            + " sender adds), recipient., event or link; for the record's " + root + " write {{ doc." + path + " }}.");
        }
    }

    private Template compile(String source, boolean asHtml) {
        String key = (asHtml ? "h:" : "p:") + source;
        Template cached = compiled.get(key);
        if (cached != null) return cached;
        try {
            Template template = new Template("notification", new StringReader(source), asHtml ? html : plain);
            if (compiled.size() > MAX_CACHED) compiled.clear();
            compiled.put(key, template);
            return template;
        } catch (IOException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "The FreeMarker template has an error: " + firstLine(invalid.getMessage()), invalid);
        }
    }

    private static Configuration configuration(boolean asHtml) {
        return SandboxedTemplates.configuration(asHtml);
    }

    /** Only plain values reach a template, so nothing exposes Java objects. */
    static Object model(Object value) {
        return SandboxedTemplates.model(value);
    }

    private static String firstLine(String message) {
        if (message == null) return "unknown error";
        String line = message.strip().split("\\R", 2)[0];
        return line.length() > 300 ? line.substring(0, 299) + "…" : line;
    }

    private static final class CappedWriter extends StringWriter {
        @Override
        public void write(String text, int offset, int length) {
            check(length);
            super.write(text, offset, length);
        }

        @Override
        public void write(char[] chars, int offset, int length) {
            check(length);
            super.write(chars, offset, length);
        }

        @Override
        public void write(int c) {
            check(1);
            super.write(c);
        }

        private void check(int more) {
            if (getBuffer().length() + more > MAX_OUTPUT)
                throw new BaobabNotificationException(BaobabNotificationException.Reason.REJECTED,
                        "The template produced more than " + MAX_OUTPUT + " characters.");
        }
    }
}
