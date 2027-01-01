package com.baobab.core.security;

import java.time.Instant;
import java.util.Optional;

/**
 * Recent confirmation of who the signed-in person is, for sensitive changes. People confirm by entering their password on
 * Baobab's own confirmation page, which runs no form scripts; the server then trusts their session for the few minutes
 * System Settings allows. Nothing is kept in the browser.
 *
 * <pre>{@code
 * @PostMapping("/api/payroll/{run}/release")
 * public void release(@PathVariable String run) {
 *     Baobab.requireConfirmed();          // refuses with CONFIRM_FIRST until the person has confirmed
 *     payroll.release(run);
 * }
 * }</pre>
 */
public interface BaobabConfirmations {

    /** Returns when the signed-in person confirmed recently; otherwise refuses with {@code CONFIRM_FIRST} (403). */
    void require();

    /** Until when the current confirmation lasts, or empty when there is none. */
    Optional<Instant> until();
}
