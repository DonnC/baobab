package com.baobab.server.sso;

import com.baobab.core.security.BaobabSignInPages;
import freemarker.core.HTMLOutputFormat;
import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Map;

/** Baobab's own pages. Every value is escaped for HTML. */
class SsoTemplates implements BaobabSignInPages {

    private final Configuration templates = new Configuration(Configuration.VERSION_2_3_32);

    SsoTemplates() {
        templates.setClassForTemplateLoading(SsoTemplates.class, "pages");
        templates.setDefaultEncoding("UTF-8");
        templates.setOutputFormat(HTMLOutputFormat.INSTANCE);
        templates.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
        templates.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        templates.setLogTemplateExceptions(false);
    }

    @Override
    public String render(String page, Map<String, Object> model) {
        StringWriter html = new StringWriter();
        try {
            templates.getTemplate(page + ".ftlh").process(model, html);
        } catch (IOException | TemplateException failure) {
            throw new IllegalStateException("The " + page + " page could not be drawn", failure);
        }
        return html.toString();
    }
}
