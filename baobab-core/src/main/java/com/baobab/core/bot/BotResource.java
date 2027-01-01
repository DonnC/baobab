package com.baobab.core.bot;

/**
 * Optional plumbing for something a bot opens and may reuse: a browser, a signed-in client, a file share. A Spring bean;
 * a bot names it in {@link BaobabBot#uses()} and gets it with {@link BotRun#resource}. Baobab opens it on first use,
 * reuses it on the same server while {@link #stillValid} says so, and closes it when the run parks or ends, or the server
 * stops. Baobab assumes nothing about logins: a resource signs in only if its own code does.
 *
 * <pre>
 * {@literal @}Component
 * class SupplierPortal implements BotResource&lt;Playwright&gt; {
 *     public String name() { return "supplier-portal"; }
 *     public Playwright open(BotRun run) { return Playwright.create(); }
 *     public void close(Playwright playwright) { playwright.close(); }
 * }
 * </pre>
 */
public interface BotResource<T> {

    /** The name bots use in {@code uses}. */
    String name();

    /** Opens it for a run. */
    T open(BotRun run) throws Exception;

    /** Whether an open one can be used again; false makes Baobab close it and open a new one. */
    default boolean stillValid(T resource) {
        return true;
    }

    /** Closes it. Exceptions are logged and ignored. */
    default void close(T resource) throws Exception {
    }
}
