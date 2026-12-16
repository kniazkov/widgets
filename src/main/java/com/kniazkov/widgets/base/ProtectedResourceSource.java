/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import com.kniazkov.webserver.ContentType;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.Objects;
import java.util.Optional;

/**
 * An application-owned, uncached GET mount. The resolver must make a fresh access decision on
 * every call. Store its data outside directories that are independently served as public files.
 */
public final class ProtectedResourceSource {
    /**
     * Canonical mount prefix with a trailing slash.
     */
    private final String prefix;
    /**
     * Application policy and resource lookup.
     */
    private final Resolver resolver;

    /**
     * Creates a protected resource mount.
     * @param prefix absolute, non-root URL prefix
     * @param resolver application access policy and resource lookup
     */
    public ProtectedResourceSource(final String prefix, final Resolver resolver) {
        this.prefix = StaticSource.canonicalRoot(prefix);
        final String first = this.prefix.substring(1).split("/")[0];
        switch (first) {
            case "scripts", "fonts", "index.html", "style.css", "widgets-stream":
                throw new IllegalArgumentException("Framework URL prefix is reserved");
            default:
                break;
        }
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * @return canonical mount prefix
     */
    String prefix() {
        return this.prefix;
    }

    /**
     * Checks a complete segment prefix, including its bare mount point.
     * @param path decoded request path
     * @return whether the path belongs to this mount
     */
    boolean matches(final String path) {
        return path.startsWith(this.prefix)
            || path.equals(this.prefix.substring(0, this.prefix.length() - 1));
    }

    /**
     * Looks up a valid resource key, without decoding or interpreting it as a file path.
     * @param path decoded request path
     * @param peer immediate transport peer
     * @return resource or denial
     * @throws IOException if the resolver fails to open the resource
     */
    Optional<Resource> resolve(final String path, final Optional<InetAddress> peer)
            throws IOException {
        if (path.length() <= this.prefix.length()) {
            return Optional.empty();
        }
        final String key = path.substring(this.prefix.length());
        try {
            StaticSource.requireRelative(key);
        } catch (final SecurityException invalid) {
            return Optional.empty();
        }
        return this.resolver.resolve(key, peer);
    }

    /**
     * Access policy and content lookup. It can be called concurrently by HTTP workers.
     */
    @FunctionalInterface
    public interface Resolver {
        /**
         * Resolves one key with an independent permission check. Return empty both for missing
         * and for denied keys. The peer does not identify the browser behind a shared proxy.
         * @param key decoded, relative resource key
         * @param peer immediate network address, or empty when unavailable
         * @return resource to send or empty to deny
         * @throws IOException if content could not be opened
         */
        Optional<Resource> resolve(String key, Optional<InetAddress> peer) throws IOException;
    }

    /**
     * Bounded content and its selected media type. Returning a resource transfers stream
     * ownership to Widgets, which reads it into memory and closes it even if reading fails.
     *
     * @param type media type
     * @param stream newly opened stream of bounded size
     */
    public record Resource(ContentType type, InputStream stream) {
        /**
         * Validates the resource metadata.
         */
        public Resource {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(stream, "stream");
        }
    }
}
