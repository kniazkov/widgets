/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import java.net.InetAddress;
import java.util.Optional;
import java.util.UUID;

/**
 * Credentials already separated from application form data by the HTTP boundary.
 */
final class ChannelAccess {
    /**
     * Authenticated transport owner.
     */
    final BrowserSession session;
    /**
     * Per-page secret presented in a header, never a query parameter.
     */
    private final String token;
    /**
     * Server-state epoch presented in a header.
     */
    private final String epoch;
    /**
     * Direct peer of the physical connection that supplied these credentials.
     */
    private final Optional<InetAddress> peer;

    /**
     * @param session authenticated transport session
     * @param token page channel secret
     * @param epoch server-state epoch
     * @param peer direct transport peer
     */
    ChannelAccess(final BrowserSession session, final String token, final String epoch,
            final Optional<InetAddress> peer) {
        this.session = session;
        this.token = token;
        this.epoch = epoch;
        this.peer = peer;
    }

    /**
     * Checks before accessing models, ACKs, queues, lifetimes or controllers.
     * Null access is allowed only for unbound in-process test/embedding clients;
     * the HTTP boundary always creates session-bound clients and supplies access.
     * @param access HTTP credentials or null for an unbound in-process client
     * @param client target client
     * @param serverId current server epoch
     */
    static void require(final ChannelAccess access, final Client client, final UUID serverId) {
        final TabContext tab = client.getTabContext();
        final BrowserSession owner = tab.getBrowserSession();
        if (access == null && owner == null) {
            return;
        }
        if (access == null || owner == null || access.session != owner
                || !serverId.toString().equals(access.epoch)
                || !SecurityPrimitives.matches(client.channelToken(), access.token)) {
            throw new ProtocolAccessException(false);
        }
        if (!owner.isActive()) {
            throw new ProtocolAccessException(true);
        }
        /*
         * Only a valid channel receives a retryable denial; do not renew or consume its state.
         */
        if (!tab.acceptsRemoteAddress(access.peer)) {
            throw ProtocolAccessException.wrongPeer();
        }
    }
}
