package com.baobab.core.naming;

/**
 * Stores naming counters for a resolved sequence scope.
 *
 * <p>The scope already includes the resolved calendar prefix and tenant identity,
 * so changing the effective period naturally resets the counter without requiring
 * special-case logic in the naming service.</p>
 */
public interface SequenceValueStore {

    /**
     * Advances and returns the next counter value for the provided scope.
     *
     * @param scope resolved naming scope
     * @return next positive sequence value
     */
    long nextValue(SequenceScope scope);
}

