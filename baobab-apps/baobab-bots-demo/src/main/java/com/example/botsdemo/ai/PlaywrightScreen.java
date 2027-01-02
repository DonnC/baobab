package com.example.botsdemo.ai;

import com.microsoft.playwright.Page;
import java.util.List;
import java.util.Map;

/** A {@link Screen} over a Playwright page: reads only what a person could see, and acts by element id. */
public class PlaywrightScreen implements Screen {
    /** Visible fields and buttons with an id, their label, and their value (a password only says whether it is filled). */
    private static final String ELEMENTS = """
            () => [...document.querySelectorAll('input[id], button[id], select[id], textarea[id]')]
              .filter(e => e.offsetParent !== null && !e.disabled)
              .map(e => ({
                id: e.id,
                kind: e.tagName === 'BUTTON' ? 'button' : (e.type === 'password' ? 'password' : 'field'),
                label: (e.labels && e.labels[0] ? e.labels[0].innerText : e.innerText || e.placeholder || '').trim(),
                value: e.tagName === 'BUTTON' ? '' : (e.type === 'password' ? (e.value ? '(filled)' : '') : e.value)
              }))""";

    private final Page page;

    public PlaywrightScreen(Page page) {
        this.page = page;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Element> elements() {
        List<Map<String, Object>> found = (List<Map<String, Object>>) page.evaluate(ELEMENTS);
        return found.stream().map(e -> new Element(text(e.get("id")), text(e.get("kind")), text(e.get("label")), text(e.get("value")))).toList();
    }

    @Override
    public String text() {
        String visible = page.innerText("body");
        return visible.length() > 4000 ? visible.substring(0, 4000) : visible;
    }

    @Override
    public void fill(String id, String value) {
        page.fill("#" + id, value);
    }

    @Override
    public void click(String id) {
        page.click("#" + id);
    }

    @Override
    public byte[] screenshot() {
        return page.screenshot();
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }
}
