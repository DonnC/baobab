package com.baobab.core.bot;

import java.time.Instant;

/** A hold on a bot or a resource, by name: runs of that bot, or runs that opened that resource, wait before their next step until {@code until}. */
public record BotHold(String target, Instant until, String reason, String by) {
}
