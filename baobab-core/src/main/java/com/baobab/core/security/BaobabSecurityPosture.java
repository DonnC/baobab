package com.baobab.core.security;

import java.time.Duration;
import java.time.Instant;

/**
 * Facts about how a workspace is protected, for a security score or a monitoring app: settings, never their values
 * when those are secrets. From {@code Baobab.securityPosture()} or {@code GET /api/system/security/posture}, for System
 * Managers of the main workspace.
 *
 * @param passwordMinimumLength      the shortest password local sign-in accepts
 * @param accountAttempts            sign-in attempts allowed for one account in each window
 * @param addressAttempts            sign-in attempts allowed from one client address in each window
 * @param attemptWindow              the window those attempts are counted in
 * @param sessionLifetime            the longest a session lasts, however active
 * @param developmentSignIn          whether development actor headers are accepted (never on a real site)
 * @param demoUsers                  whether known demo machine credentials are seeded
 * @param directorySignIn            whether directory (LDAP) sign-in is on
 * @param directoryEncrypted         whether directory sign-in uses LDAPS; false when it is off
 * @param siteKeyRotatedAt           when the site key was last rotated; null when never
 * @param systemManagers             enabled users with the System Manager role in this workspace
 * @param apiCredentials             users of this workspace with an API secret
 * @param checkedAt                  when these facts were read
 */
public record BaobabSecurityPosture(int passwordMinimumLength, int accountAttempts, int addressAttempts,
                                    Duration attemptWindow, Duration sessionLifetime, boolean developmentSignIn,
                                    boolean demoUsers, boolean directorySignIn, boolean directoryEncrypted,
                                    Instant siteKeyRotatedAt, long systemManagers, long apiCredentials, Instant checkedAt) {
}
