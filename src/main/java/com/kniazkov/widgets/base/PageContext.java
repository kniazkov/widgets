/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import java.net.InetAddress;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Context of a page creation request.
 * <p>
 * Provides request- and client-specific information available when a {@link Page}
 * builds its widget tree. A new {@code PageContext} instance is created for each
 * page request.
 */
public class PageContext {
    /**
     * Public snapshot evaluated once for this interactive creation.
     */
    Optional<PublicDocument> publicDocument = Optional.empty();

    /**
     * Server-only transport address captured for this page creation.
     */
    private final Optional<InetAddress> remoteAddress;

    /**
     * Creates an empty page context.
     */
    public PageContext() {
        this(Optional.empty());
    }

    /**
     * @param remoteAddress immediate HTTP transport peer, if provided by the server
     */
    PageContext(final Optional<InetAddress> remoteAddress) {
        this.remoteAddress = remoteAddress;
    }

    /**
     * This is the direct peer of the HTTP request that created this page. Behind a reverse
     * proxy it is normally the proxy, not the original visitor. Forwarding headers and
     * browser parameters are not used; the address is not included in the Widgets protocol.
     *
     * @return the peer address, or empty for a context without an HTTP transport
     */
    public Optional<InetAddress> getRemoteAddress() {
        return this.remoteAddress;
    }

    /**
     * A unique identifier for the browser/client instance.
     * <p>
     * This UUID is generated once per browser installation and persists across sessions
     * and page reloads, as long as the browser's local storage is not cleared.
     * It can be used for non-sensitive preferences, but is untrusted client input.
     * Never use it alone to identify an authenticated user or authorize private data.
     */
    public UUID browserId;

    /**
     * Server-authenticated transport session. Set for HTTP-created pages; may be null
     * for manually constructed contexts. Revoke on authentication changes. This is not
     * the application user, and browserId remains untrusted client-provided metadata.
     */
    public BrowserSession browserSession;

    /**
     * Server-owned, revocable identity for this tab's live document. Shared by internal
     * navigations, independent of browserId and Client IDs. Applications must check
     * isActive() and real-user permissions at every privileged operation. The server
     * populates this field; manually constructed contexts may leave it null.
     */
    public TabContext tabContext;

    /**
     * Indicates whether the page request comes from a mobile device.
     * <p>
     * This value is determined from client/browser characteristics and may be used
     * to adapt layout, behavior, or resource selection for mobile clients.
     */
    public boolean mobile;

    /**
     * URL query parameters extracted from the request.
     * <p>
     * For example, a request to {@code /page?id=123&mode=edit} results in a map containing:
     * <ul>
     *     <li>{@code "id" → "123"}</li>
     *     <li>{@code "mode" → "edit"}</li>
     * </ul>
     * The map is never {@code null} but may be empty if no parameters were supplied.
     */
    public Map<String, String> parameters;
}
