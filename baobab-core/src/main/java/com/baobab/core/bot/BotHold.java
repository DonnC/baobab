package com.baobab.core.bot;

import java.time.Instant;

/** A hold on a named target: runs of every bot that uses it wait before their next step until {@code until}. */
public record BotHold(String target, Instant until, String reason, String by) {
}
