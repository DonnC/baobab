package com.example.botsdemo.ai;

/** Chooses the next move towards a goal from what the page shows and the moves so far. */
@FunctionalInterface
public interface Decider {
    PageAction next(String goal, String page, String movesSoFar);
}
