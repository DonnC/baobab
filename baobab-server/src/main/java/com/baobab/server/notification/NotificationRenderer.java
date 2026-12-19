package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.SimpleTemplate;
import freemarker.cache.StringTemplateLoader;
import freemarker.core.HTMLOutputFormat;
import freemarker.core.PlainTextOutputFormat;
import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.SimpleObjectWrapper;
import freemarker.template.Template;
import freemarker.template.TemplateExceptionHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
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

    /** Checks that a template compiles, without running it. */
    public void check(String engine, String source, boolean asHtml) {
        if (FREEMARKER.equals(engine) && source != null && !source.isEmpty()) compile(source, asHtml);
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
        Configuration configuration = new Configuration(Configuration.VERSION_2_3_32);
        configuration.setOutputFormat(asHtml ? HTMLOutputFormat.INSTANCE : PlainTextOutputFormat.INSTANCE);
        // A body written in Desk's Text Editor turns <#if> into text, so [#if] works too; the first tag decides.
        configuration.setTagSyntax(Configuration.AUTO_DETECT_TAG_SYNTAX);
        configuration.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
        configuration.setAPIBuiltinEnabled(false);
        configuration.setObjectWrapper(new SimpleObjectWrapper(Configuration.VERSION_2_3_32));
        configuration.setTemplateLoader(new StringTemplateLoader());   // nothing to #include or #import
        configuration.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        configuration.setLogTemplateExceptions(false);
        configuration.setWrapUncheckedExceptions(true);
        configuration.setDefaultEncoding("UTF-8");
        return configuration;
    }

    /** Only plain values reach a template, so nothing exposes Java objects. */
    @SuppressWarnings("unchecked")
    static Object model(Object value) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> { if (key != null && entry != null) copy.put(key.toString(), model(entry)); });
            return copy;
        }
        if (value instanceof Collection<?> items) {
            List<Object> copy = new ArrayList<>();
            for (Object item : items) copy.add(item == null ? "" : model(item));
            return copy;
        }
        return value.toString();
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
