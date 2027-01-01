package com.baobab.core.job;

/** A job was added on this server; the worker starts it once the adding transaction commits. */
public record JobQueuedEvent(String name) {
}
