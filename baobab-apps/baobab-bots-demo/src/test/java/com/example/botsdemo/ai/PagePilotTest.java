package com.example.botsdemo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The pilot's checks, with a fake page and a scripted model: no browser, no tokens. */
class PagePilotTest {

    /** A sign-in form that shows a reference after Register. */
    static final class FakeRegistry implements Screen {
        final Map<String, String> values = new HashMap<>();
        boolean signedIn;
        boolean registered;
        final List<String> typedPasswords = new ArrayList<>();

        @Override
        public List<Element> elements() {
            if (!signedIn) return List.of(new Element("reg-user", "field", "User", values.getOrDefault("reg-user", "")),
                    new Element("reg-password", "password", "Password", values.containsKey("reg-password") ? "(filled)" : ""),
                    new Element("reg-signin-button", "button", "Sign in", ""));
            return List.of(new Element("reg-name", "field", "Supplier name", values.getOrDefault("reg-name", "")),
                    new Element("reg-register-button", "button", "Register", ""));
        }

        @Override
        public String text() {
            return registered ? "Registered. Reference: REG-123456" : "Sample Supplier Registry";
        }

        @Override
        public void fill(String id, String value) {
            if (id.equals("reg-password")) typedPasswords.add(value);
            values.put(id, value);
        }

        @Override
        public void click(String id) {
            if (id.equals("reg-signin-button")) signedIn = "secret".equals(values.get("reg-password"));
            if (id.equals("reg-register-button")) registered = true;
        }

        @Override
        public byte[] screenshot() {
            return new byte[0];
        }
    }

    private static Decider scripted(PageAction... moves) {
        Iterator<PageAction> next = List.of(moves).iterator();
        return (goal, page, so) -> next.hasNext() ? next.next() : new PageAction("give_up", null, null, "no more moves");
    }

    private static boolean reference(Screen screen) {
        return screen.text().contains("Reference: REG-");
    }

    @Test
    void reachesTheGoalAndFillsSecretsTheModelNeverSees() {
        FakeRegistry page = new FakeRegistry();
        List<String> seen = new ArrayList<>();
        Decider model = scripted(new PageAction("fill", "reg-user", "{{user}}", "sign in"),
                new PageAction("fill", "reg-password", "{{password}}", "sign in"),
                new PageAction("click", "reg-signin-button", null, "sign in"),
                new PageAction("fill", "reg-name", "Acme", "the supplier"),
                new PageAction("click", "reg-register-button", null, "register"),
                new PageAction("done", null, null, "reference shown"));
        Decider watching = (goal, shown, so) -> { seen.add(shown); return model.next(goal, shown, so); };

        PagePilot.Outcome outcome = new PagePilot(watching, Map.of("user", "demo", "password", "secret"), 10)
                .fly(page, "register Acme", PagePilotTest::reference, (move, line, screen) -> {});

        assertThat(outcome.reached()).isTrue();
        assertThat(page.typedPasswords).containsExactly("secret");
        assertThat(String.join("\n", seen)).doesNotContain("secret");
        assertThat(String.join("\n", outcome.moves())).contains("{{password}}").doesNotContain("secret");
    }

    @Test
    void refusesMovesOffThePageAndDoesNotBelieveAnEarlyDone() {
        FakeRegistry page = new FakeRegistry();
        Decider model = scripted(new PageAction("click", "delete-everything", null, "why not"),
                new PageAction("click", "reg-user", null, "a field, not a button"),
                new PageAction("done", null, null, "looks done"),
                new PageAction("navigate", "http://elsewhere", null, "leave"));

        PagePilot.Outcome outcome = new PagePilot(model, Map.of(), 4).fly(page, "register", PagePilotTest::reference, (m, l, s) -> {});

        assertThat(outcome.reached()).isFalse();
        assertThat(outcome.moves()).hasSize(4);
        assertThat(outcome.moves().get(0)).contains("no delete-everything on the page");
        assertThat(outcome.moves().get(1)).contains("is not a button");
        assertThat(outcome.moves().get(2)).contains("doesn't show the goal reached");
        assertThat(outcome.moves().get(3)).contains("unknown action");
        assertThat(page.signedIn).isFalse();
    }

    @Test
    void stopsWhenTheModelGivesUp() {
        PagePilot.Outcome outcome = new PagePilot(scripted(), Map.of(), 5).fly(new FakeRegistry(), "x", PagePilotTest::reference, (m, l, s) -> {});
        assertThat(outcome.reached()).isFalse();
        assertThat(outcome.reason()).startsWith("The model gave up");
    }
}
