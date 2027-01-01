package com.baobab.server.template;

import freemarker.cache.StringTemplateLoader;
import freemarker.core.HTMLOutputFormat;
import freemarker.core.PlainTextOutputFormat;
import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.SimpleObjectWrapper;
import freemarker.template.TemplateExceptionHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FreeMarker for templates people write in Desk (notification bodies, print layouts): no class instantiation, no Java
 * API access, no includes, and only plain values in the model. Callers cap the output.
 */
public final class SandboxedTemplates {

    private SandboxedTemplates() {
    }

    /** A sandboxed configuration that escapes HTML ({@code asHtml}) or writes plain text. */
    public static Configuration configuration(boolean asHtml) {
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
    public static Object model(Object value) {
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

    /** The first line of a template error, at most 300 characters, for messages people read. */
    public static String firstLine(String message) {
        if (message == null) return "unknown error";
        String[] lines = message.strip().split("\\R");
        String line = lines[0];
        // FreeMarker names the missing value on the next line ("==> raw.items  [in template ...]"): keep it.
        if (line.endsWith(":") && lines.length > 1) {
            String next = Arrays.stream(lines).skip(1).map(String::strip).filter(text -> !text.isEmpty()).findFirst().orElse("");
            line = line + " " + next.replaceFirst("^==>\\s*", "").replaceFirst("\\s*\\[in template.*$", "");
        }
        return line.length() > 300 ? line.substring(0, 299) + "…" : line;
    }
}
