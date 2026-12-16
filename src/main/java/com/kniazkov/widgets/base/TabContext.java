/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import java.net.InetAddress;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Revocable identity shared by pages in one live browser document. This is not
 * authorization: applications must check the real user and business permissions.
 * Full document reloads deliberately create a new context.
 */
public final class TabContext {
    /**
     * Server-generated identity, never reused after revocation or expiration.
     */
    private final UUID id = UUID.randomUUID();

    /**
     * Browser owning this context.
     */
    private final UUID browserId;

    /**
     * Server-verified transport owner, or null for unbound in-process contexts.
     */
    private BrowserSession browserSession;

    /**
     * Initial transport peer when this document is address-bound, otherwise empty.
     */
    private final Optional<InetAddress> boundAddress;

    /**
     * Maximum inactivity in nanoseconds.
     */
    private final long lifetime;

    /**
     * Monotonic clock, injectable for expiry tests.
     */
    private final LongSupplier clock;

    /**
     * Last accepted activity.
     */
    private long lastActivity;

    /**
     * Terminal revocation flag.
     */
    private boolean revoked;

    /**
     * @param session verified transport owner
     * @param browserId untrusted application browser identifier
     * @param milliseconds inactivity timeout
     */
    TabContext(final BrowserSession session, final UUID browserId, final long milliseconds) {
        this(session, browserId, milliseconds, Optional.empty());
    }

    /**
     * @param session verified transport owner
     * @param browserId untrusted browser identifier
     * @param milliseconds inactivity timeout
     * @param boundAddress direct peer required by this document, or empty
     */
    TabContext(final BrowserSession session, final UUID browserId, final long milliseconds,
            final Optional<InetAddress> boundAddress) {
        this(browserId, milliseconds, System::nanoTime, boundAddress);
        this.browserSession = session;
    }

    /**
     * @return verified transport owner, or null for an in-process context
     */
    BrowserSession getBrowserSession() {
        return this.browserSession;
    }

    /**
     * Creates an isolated document identity.
     *
     * @param browserId owning browser
     * @param milliseconds inactivity timeout
     */
    TabContext(final UUID browserId, final long milliseconds) {
        this(browserId, milliseconds, System::nanoTime);
    }

    /**
     * Creates an isolated document identity.
     *
     * @param browserId owning browser
     * @param milliseconds inactivity timeout
     * @param clock monotonic clock
     */
    TabContext(final UUID browserId, final long milliseconds, final LongSupplier clock) {
        this(browserId, milliseconds, clock, Optional.empty());
    }

    /**
     * @param browserId owning browser
     * @param milliseconds inactivity timeout
     * @param clock monotonic clock
     * @param boundAddress direct peer required by this document, or empty
     */
    private TabContext(final UUID browserId, final long milliseconds, final LongSupplier clock,
            final Optional<InetAddress> boundAddress) {
        this.boundAddress = Objects.requireNonNull(boundAddress, "boundAddress");
        this.browserId = Objects.requireNonNull(browserId, "browserId");
        this.lifetime = TimeUnit.MILLISECONDS.toNanos(milliseconds);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.lastActivity = clock.getAsLong();
    }

    /**
     * Check the immutable binding without renewing or revoking the original document.
     * @param peer the current physical connection's peer, if known
     * @return whether this address is permitted to use the document
     */
    boolean acceptsRemoteAddress(final Optional<InetAddress> peer) {
        return this.boundAddress.isEmpty() || this.boundAddress.equals(peer);
    }

    /**
     * Returns the identity shared by this document's pages.
     *
     * @return stable server-issued context identity
     */
    public UUID getId() {
        return this.id;
    }

    /**
     * Returns the original browser identity.
     *
     * @return owning browser identity (not the selected customer)
     */
    public UUID getBrowserId() {
        return this.browserId;
    }

    /**
     * Checks revocation and idle expiration without renewing the context.
     *
     * @return whether this context can still be used
     */
    public synchronized boolean isActive() {
        if (this.clock.getAsLong() - this.lastActivity >= this.lifetime) {
            this.revoked = true;
        }
        return !this.revoked && (this.browserSession == null || this.browserSession.isActive());
    }

    /**
     * Permanently ends this context. Already executing application operations are not
     * interrupted; applications must serialize their own authorization and mutations.
     * Subsequent protocol events and uploads from its old clients are rejected.
     */
    public synchronized void revoke() {
        this.revoked = true;
    }

    /**
     * Renews only a still-live context; activity never resurrects a revoked identity.
     *
     * @return whether activity was accepted
     */
    synchronized boolean touch() {
        if (!this.isActive()) {
            return false;
        }
        this.lastActivity = this.clock.getAsLong();
        return true;
    }
}
