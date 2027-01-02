package com.example.botsdemo.ai;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;

/**
 * Asks the workspace's model (AI Settings) for the next move, as the bot's Run as user: the tokens count towards that
 * user's and the workspace's limits, and a call past a limit is refused. The answer is a {@link PageAction}.
 */
public class BaobabDecider implements Decider {
    private static final String RULES = """
            You operate a web page for a back-office bot, one move at a time, to reach the goal.
            Reply with one move: action is fill, click, done or give_up; target is the id of a field or button
            listed on the page; value is what to type for fill; reason is one short sentence.
            Use only ids that are listed. Never invent values the goal doesn't give. For secrets, type the
            placeholder the goal names, such as {{password}}; you never see real secrets.
            Say done only when the page shows the goal was reached, and give_up if it can't be.""";

    /** Fails early when the workspace has no usable model, so the run says why instead of failing on a call. */
    public BaobabDecider() {
        if (!Baobab.ai().available()) throw new BaobabValidationException("AI is off or has no model. Turn it on in AI Settings.");
    }

    @Override
    public PageAction next(String goal, String page, String movesSoFar) {
        return Baobab.ai().client().prompt()
                .system(RULES)
                .user("Goal:\n" + goal + "\n\nPage now:\n" + page + "\n\nMoves so far:\n" + (movesSoFar.isBlank() ? "none" : movesSoFar))
                .call().entity(PageAction.class);
    }
}
