package com.baobab.server.auth;

import com.baobab.core.limit.BaobabLimit;
import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.limit.LimitResult;
import java.time.Duration;
import java.util.Locale;
import java.util.function.ToIntFunction;

/**
 * Sign-in protection, counted on every server of the site through {@link BaobabLimits} (Redis): wrong passwords per
 * account, per account from each address, per address, and wrong API or connected-app secrets per address. Each
 * count starts with the first attempt and ends a window later. Subjects are hashed before they are stored, so no
 * account name or address is kept.
 */
public class LoginRateLimiter {
    public record Decision(boolean allowed, long retryAfterSeconds) {
        static Decision of(LimitResult result) {
            return new Decision(result.allowed(), result.retryAfterSeconds());
        }
    }

    private final int accountLimit;
    private final BaobabLimit accounts;
    private final BaobabLimit passwordChecks;
    private final BaobabLimit verifications;
    private final BaobabLimit addresses;
    private final BaobabLimit accountFromAddress;
    private final BaobabLimit clients;
    private volatile ToIntFunction<String> workspaceLimit = tenant -> Integer.MAX_VALUE;

    public LoginRateLimiter(int accountLimit, int addressLimit, long seconds, BaobabLimits limits) {
        if (accountLimit < 1 || addressLimit < 1 || seconds < 1 || seconds > 86400)
            throw new IllegalArgumentException("Invalid login limit configuration");
        this.accountLimit = accountLimit;
        Duration window = Duration.ofSeconds(seconds);
        // Site-wide: the workspace is part of each subject, and sign-in runs before a workspace is chosen.
        this.accounts = limits.attempts("baobab.sign-in.account", accountLimit * 10L, window).siteWide();
        this.passwordChecks = limits.attempts("baobab.sign-in.password-check", accountLimit, window).siteWide();
        this.verifications = limits.attempts("baobab.sign-in.verification", accountLimit, window).siteWide();
        this.addresses = limits.attempts("baobab.sign-in.address", addressLimit, window).siteWide();
        this.accountFromAddress = limits.attempts("baobab.sign-in.account-from-address", accountLimit, window).siteWide();
        this.clients = limits.attempts("baobab.sign-in.client-secret", accountLimit * 2L, window).siteWide();
    }

    /**
     * Lets each workspace allow fewer wrong passwords per account than the server does (System Settings). It never
     * allows more; a failure to read it keeps the server's limit.
     */
    public void limitAccountsBy(ToIntFunction<String> limit) {
        this.workspaceLimit = limit == null ? tenant -> Integer.MAX_VALUE : limit;
    }

    private int accountLimit(String tenant) {
        try {
            return Math.max(1, Math.min(accountLimit, workspaceLimit.applyAsInt(tenant)));
        } catch (RuntimeException unreadable) {
            return accountLimit;
        }
    }

    private static String accountKey(String tenant, String username) {
        return tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT);
    }

    public Decision account(String tenant, String username) {
        return Decision.of(accounts.allowing(accountLimit(tenant)).hit(accountKey(tenant, username)));
    }

    /**
     * A signed-in person confirming their password or changing it. Its own counters, so nobody else's sign-in or
     * verification attempts can stop someone changing a leaked password.
     */
    public Decision passwordCheck(String tenant, String username) {
        return Decision.of(passwordChecks.allowing(accountLimit(tenant)).hit(accountKey(tenant, username)));
    }

    /** Starting or completing a sign-in verification or enrolment for an address someone typed: its own counters. */
    public Decision verification(String tenant, String username) {
        return Decision.of(verifications.allowing(accountLimit(tenant)).hit(accountKey(tenant, username)));
    }

    public Decision address(String address) {
        return Decision.of(addresses.hit(address));
    }

    /**
     * A sign-in: limited per account from each address, so someone guessing cannot lock the real person out from
     * elsewhere, and per account overall at ten times that, so guessing spread over many addresses still stops.
     */
    public Decision signIn(String tenant, String username, String address) {
        String account = accountKey(tenant, username);
        int limit = accountLimit(tenant);
        Decision near = Decision.of(accountFromAddress.allowing(limit).hit(account + "/" + address));
        if (!near.allowed()) return near;
        return Decision.of(accounts.allowing(limit * 10L).hit(account));
    }

    /**
     * A wrong API or connected-app secret, counted per address only: a client id is whatever the caller typed, so
     * counting by it would let one caller create a counter per invented id.
     */
    public Decision clientFailure(String tenant, String address) {
        return Decision.of(clients.hit(tenant.length() + ":" + tenant + "/" + address));
    }

    /** Whether this address has used up its wrong-secret tries. */
    public boolean clientBlocked(String tenant, String address) {
        return clients.reached(tenant.length() + ":" + tenant + "/" + address);
    }
}
