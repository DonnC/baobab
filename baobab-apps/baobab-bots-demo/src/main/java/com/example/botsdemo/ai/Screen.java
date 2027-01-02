package com.example.botsdemo.ai;

import java.util.List;

/**
 * What the AI pilot can see and do on a page: the visible fields and buttons, the visible text, and fill, click and
 * screenshot. {@link PlaywrightScreen} is the real one; tests use a fake.
 */
public interface Screen {

    /** A field or button on the page. A password field's value is never given, only whether it is filled. */
    record Element(String id, String kind, String label, String value) {}

    /** The fields and buttons a person could use now. */
    List<Element> elements();

    /** The page's visible text, such as headings and messages. */
    String text();

    void fill(String id, String value);

    void click(String id);

    byte[] screenshot();
}
