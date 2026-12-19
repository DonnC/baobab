package com.baobab.core.job;

/** Capacity classes, not elapsed-time promises or forced thread timeouts. */
public enum JobWorkload {
    SHORT, NORMAL, LONG;
    public String queueName() { return switch(this) { case SHORT -> JobQueues.SHORT; case NORMAL -> JobQueues.NORMAL; case LONG -> JobQueues.LONG; }; }
}
