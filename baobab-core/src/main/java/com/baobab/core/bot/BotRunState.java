package com.baobab.core.bot;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/** Where a bot run is. The labels are what Desk shows and what the Bot Run's State field holds. */
public enum BotRunState {
    QUEUED("Queued"),
    RUNNING("Running"),
    /** Parked: waiting for a signal, another run, a hold to end, or a try-later time. Holds no thread or resource. */
    WAITING("Waiting"),
    PAUSED("Paused"),
    /** A step may have half-done something, or the bot asked for a person. Try again or Stop. */
    NEEDS_CHECKING("Needs checking"),
    FAILED("Failed"),
    DONE("Done"),
    STOPPED("Stopped"),
    /** Started while its bot was off; nothing ran. Start now runs it. */
    NOT_STARTED("Not started");

    /** States a run can still leave on its own or with a person's help. */
    public static final Set<BotRunState> UNFINISHED = EnumSet.of(QUEUED, RUNNING, WAITING, PAUSED, NEEDS_CHECKING);
    /** States that end a run. */
    public static final Set<BotRunState> FINISHED = EnumSet.of(FAILED, DONE, STOPPED, NOT_STARTED);

    private final String label;

    BotRunState(String label) {
        this.label = label;
    }

    @JsonValue
    public String label() {
        return label;
    }

    public boolean finished() {
        return FINISHED.contains(this);
    }

    public static BotRunState of(String label) {
        return Arrays.stream(values()).filter(state -> state.label.equals(label) || state.name().equals(label)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown bot run state " + label));
    }
}
