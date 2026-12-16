/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import com.kniazkov.webserver.SslOptions;
import com.kniazkov.widgets.common.WebFont;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable configuration used when starting a widget application.
 */
public final class Options {
    /**
     * Browser tab title.
     */
    private final String title;

    /**
     * Explicit external HTTP(S) origin, required behind a TLS/re-hosting proxy.
     */
    private final String publicOrigin;

    /**
     * Public favicon URL.
     */
    private final String faviconUrl;

    /**
     * Search result description.
     */
    private final String description;

    /**
     * Crawler indexing directives.
     */
    private final String robots;

    /**
     * Document language tag.
     */
    private final String language;

    /**
     * Default maximum lifetime of an inactive browser client, in milliseconds.
     */
    private static final long DEFAULT_CLIENT_LIFETIME = 3L * 60L * 1000L;

    /**
     * Default root directory for public application files.
     */
    private static final String DEFAULT_WWW_ROOT = "www";

    /**
     * Default HTTP port.
     */
    private static final int DEFAULT_PORT = 8080;

    /**
     * Default maximum number of concurrently processed connections.
     */
    private static final int DEFAULT_MAX_WORKERS = 100;

    /**
     * Default binary upload chunk size.
     */
    private static final int DEFAULT_CHUNK_SIZE = 64 * 1024;

    /**
     * Default maximum size of one complete uploaded file.
     */
    private static final int DEFAULT_MAX_FILE_SIZE = 128 * 1024 * 1024;

    /**
     * Maximum lifetime of an inactive browser client, in milliseconds.
     */
    private final long clientLifetime;

    /**
     * Root directory for public application files.
     */
    private final String wwwRoot;

    /**
     * HTTP or HTTPS listener port.
     */
    private final int port;

    /**
     * Local listener address, or {@code null} to bind to every local address.
     */
    private final InetAddress bindAddress;

    /**
     * Maximum number of concurrently processed connections.
     */
    private final int maxWorkers;

    /**
     * HTTPS configuration, or {@code null} for plain HTTP.
     */
    private final SslOptions sslOptions;

    /**
     * Binary upload chunk size.
     */
    private final int chunkSize;

    /**
     * Maximum size of one complete uploaded file.
     */
    private final int maxFileSize;

    /**
     * Upload resource and temporary storage policy.
     */
    private final com.kniazkov.widgets.common.UploadLimits uploadLimits;

    /**
     * Maximum number of concurrent file processing callbacks.
     */
    private final int uploadWorkers;

    /**
     * Maximum queued callbacks before upload backpressure.
     */
    private final int uploadQueueCapacity;

    /**
     * Queue budgets for each page protocol runtime.
     */
    private final ProtocolLimits protocolLimits;

    /**
     * Whether browser and server debug logging is enabled.
     */
    private final boolean debug;

    /**
     * Whether HTTP-created document channels are bound to their initial transport peer.
     */
    private final boolean bindPageToRemoteAddress;

    /**
     * Fonts whose stylesheets are connected to every application page.
     */
    private final List<WebFont> webFonts;

    /**
     * Explicit public static resource mounts.
     */
    private final List<StaticSource> staticSources;

    /**
     * Application-owned protected resource mounts.
     */
    private final List<ProtectedResourceSource> protectedResources;

    /**
     * Creates immutable options from a builder snapshot.
     *
     * @param builder source builder
     */
    private Options(final Builder builder) {
        this.title = builder.title;
        this.publicOrigin = builder.publicOrigin;
        this.faviconUrl = builder.faviconUrl;
        this.description = builder.description;
        this.robots = builder.robots;
        this.language = builder.language;
        this.clientLifetime = builder.clientLifetime;
        this.wwwRoot = builder.wwwRoot;
        this.port = builder.port;
        this.bindAddress = builder.bindAddress;
        this.maxWorkers = builder.maxWorkers;
        this.sslOptions = builder.sslOptions;
        this.chunkSize = builder.chunkSize;
        this.maxFileSize = builder.maxFileSize;
        this.uploadLimits = builder.uploadLimits;
        this.uploadWorkers = builder.uploadWorkers;
        this.protocolLimits = builder.protocolLimits;
        this.uploadQueueCapacity = builder.uploadQueueCapacity == 0
            ? Math.min(1024, builder.uploadLimits.filesPerApplication())
            : builder.uploadQueueCapacity;
        this.debug = builder.debug;
        this.bindPageToRemoteAddress = builder.bindPageToRemoteAddress;
        this.webFonts = List.copyOf(builder.webFonts);
        this.staticSources = List.copyOf(builder.staticSources);
        this.protectedResources = List.copyOf(builder.protectedResources);
        for (final ProtectedResourceSource mount : this.protectedResources) {
            for (final StaticSource source : this.staticSources) {
                if (overlaps(mount.prefix(), source.getPrefix())) {
                    throw new IllegalArgumentException(
                        "Public and protected resource mounts overlap");
                }
            }
        }
    }

    /**
     * Selects the unique protected resource mount without public fallback.
     * @param path request path
     * @return matching mount, or null
     */
    ProtectedResourceSource protectedResource(final String path) {
        for (final ProtectedResourceSource mount : this.protectedResources) {
            if (mount.matches(path)) {
                return mount;
            }
        }
        return null;
    }

    /**
     * Compares canonical prefixes, each ending in a segment separator.
     * @param first first prefix
     * @param second second prefix
     * @return whether the mounts share any path
     */
    private static boolean overlaps(final String first, final String second) {
        return first.startsWith(second) || second.startsWith(first);
    }

    /**
     * Returns the trusted origin used for protocol requests and session cookies.
     * @return configured external origin, or empty for the direct listener origin
     */
    public String getPublicOrigin() {
        return this.publicOrigin;
    }

    /**
     * Returns the maximum lifetime of an inactive browser client.
     *
     * @return lifetime in milliseconds
     */
    public long getClientLifetime() {
        return this.clientLifetime;
    }

    /**
     * Returns the root directory for public application files.
     *
     * @return public-file root
     */
    public String getWwwRoot() {
        return this.wwwRoot;
    }

    /**
     * Returns the HTTP or HTTPS listener port.
     *
     * @return configured port; {@code 0} requests an automatically selected port
     */
    public int getPort() {
        return this.port;
    }

    /**
     * Returns the local listener address.
     *
     * @return configured address, or an empty optional to bind to every local address
     */
    public Optional<InetAddress> getBindAddress() {
        return Optional.ofNullable(this.bindAddress);
    }

    /**
     * Returns the maximum number of concurrently processed connections.
     *
     * @return worker limit
     */
    public int getMaxWorkers() {
        return this.maxWorkers;
    }

    /**
     * Returns the HTTPS configuration.
     *
     * @return SSL options, or an empty optional for plain HTTP
     */
    public Optional<SslOptions> getSslOptions() {
        return Optional.ofNullable(this.sslOptions);
    }

    /**
     * Returns the binary upload chunk size.
     *
     * @return chunk size in bytes
     */
    public int getChunkSize() {
        return this.chunkSize;
    }

    /**
     * Returns the maximum size of one complete uploaded file.
     *
     * @return file size limit in bytes
     */
    public int getMaxFileSize() {
        return this.maxFileSize;
    }

    /**
     * Returns upload resource budgets shared by application clients.
     * @return upload resource budgets shared by application clients
     */
    public com.kniazkov.widgets.common.UploadLimits getUploadLimits() {
        return this.uploadLimits;
    }


    /**
     * @return maximum concurrently executing upload callbacks
     */
    public int getUploadWorkers() {
        return this.uploadWorkers;
    }

    /**
     * @return maximum pending upload callbacks
     */
    public int getUploadQueueCapacity() {
        return this.uploadQueueCapacity;
    }

    /**
     * @return per-runtime transport and retention budgets
     */
    public ProtocolLimits getProtocolLimits() {
        return this.protocolLimits;
    }

    /**
     * Returns whether browser and server debug logging is enabled.
     *
     * @return debug flag
     */
    public boolean isDebug() {
        return this.debug;
    }

    /**
     * @return whether each live browser document is bound to its initial transport address
     */
    public boolean isPageBoundToRemoteAddress() {
        return this.bindPageToRemoteAddress;
    }

    /**
     * Returns fonts connected to every application page.
     *
     * @return immutable font list in registration order
     */
    public List<WebFont> getWebFonts() {
        return this.webFonts;
    }

    /**
     * Returns the registered static mounts.
     *
     * @return immutable list in registration order
     */
    public List<StaticSource> getStaticSources() {
        return this.staticSources;
    }

    /**
     * Returns the browser tab title.
     *
     * @return configured value; empty means omitted for optional head elements
     */
    public String getTitle() {
        return this.title;
    }

    /**
     * Returns the public favicon url.
     *
     * @return configured value; empty means omitted for optional head elements
     */
    public String getFaviconUrl() {
        return this.faviconUrl;
    }

    /**
     * Returns the search result description.
     *
     * @return configured value; empty means omitted for optional head elements
     */
    public String getDescription() {
        return this.description;
    }

    /**
     * Returns the crawler indexing directives.
     *
     * @return configured value; empty means omitted for optional head elements
     */
    public String getRobots() {
        return this.robots;
    }

    /**
     * Returns the document language tag.
     *
     * @return configured value; empty means omitted for optional head elements
     */
    public String getLanguage() {
        return this.language;
    }

    /**
     * Builds immutable application options.
     */
    public static final class Builder {
        /**
         * Browser tab title.
         */
        private String title = "";

        /**
         * Explicit external origin; forwarding headers are never trusted implicitly.
         */
        private String publicOrigin = "";

        /**
         * Public favicon URL.
         */
        private String faviconUrl = "";

        /**
         * Search result description.
         */
        private String description = "";

        /**
         * Crawler indexing directives.
         */
        private String robots = "";

        /**
         * Document language tag.
         */
        private String language = "en";

        /**
         * Maximum lifetime of an inactive browser client, in milliseconds.
         */
        private long clientLifetime = DEFAULT_CLIENT_LIFETIME;

        /**
         * Root directory for public application files.
         */
        private String wwwRoot = DEFAULT_WWW_ROOT;

        /**
         * HTTP or HTTPS listener port.
         */
        private int port = DEFAULT_PORT;

        /**
         * Local listener address.
         */
        private InetAddress bindAddress;

        /**
         * Maximum number of concurrently processed connections.
         */
        private int maxWorkers = DEFAULT_MAX_WORKERS;

        /**
         * HTTPS configuration.
         */
        private SslOptions sslOptions;

        /**
         * Binary upload chunk size.
         */
        private int chunkSize = DEFAULT_CHUNK_SIZE;

        /**
         * Maximum size of one complete uploaded file.
         */
        private int maxFileSize = DEFAULT_MAX_FILE_SIZE;

        /**
         * Upload storage and resource budgets.
         */
        private com.kniazkov.widgets.common.UploadLimits uploadLimits =
            com.kniazkov.widgets.common.UploadLimits.defaults();

        /**
         * Concurrent processing callbacks per application.
         */
        private int uploadWorkers = 4;

        /**
         * Explicit queue cap, or zero to retain the existing upload reservation cap.
         */
        private int uploadQueueCapacity;

        /**
         * Queue budgets for each page runtime.
         */
        private ProtocolLimits protocolLimits = ProtocolLimits.defaults();

        /**
         * Configures limits for protocol backpressure and replay.
         *
         * @param limits per-runtime budgets
         * @return this builder
         */
        public Builder setProtocolLimits(final ProtocolLimits limits) {
            this.protocolLimits = java.util.Objects.requireNonNull(limits);
            return this;
        }

        /**
         * Sets bounded background file processing capacity independently of upload reservations.
         *
         * @param workers concurrent callbacks, 1 to 32
         * @param queued queued callbacks, 1 to 1024
         * @return this builder
         */
        public Builder setUploadProcessing(final int workers, final int queued) {
            if (workers < 1 || workers > 32 || queued < 1 || queued > 1024) {
                throw new IllegalArgumentException("Invalid upload processing capacity");
            }
            this.uploadWorkers = workers;
            this.uploadQueueCapacity = queued;
            return this;
        }

        /**
         * Whether browser and server debug logging is enabled.
         */
        private boolean debug = true;

        /**
         * Opt-in address comparison for server-owned document channels.
         */
        private boolean bindPageToRemoteAddress;

        /**
         * Fonts to connect to every application page.
         */
        private final List<WebFont> webFonts = new ArrayList<>();

        /**
         * Public static resource mounts.
         */
        private final List<StaticSource> staticSources = new ArrayList<>();

        /**
         * Protected mounts registered by the application.
         */
        private final List<ProtectedResourceSource> protectedResources = new ArrayList<>();

        /**
         * Sets the external origin used by CSRF checks and Secure session cookies.
         * Configure this explicitly behind a reverse proxy; forwarded headers are ignored.
         * @param value absolute HTTP(S) origin, without a path, query or credentials
         * @return this builder
         */
        public Builder setPublicOrigin(final String value) {
            Objects.requireNonNull(value, "Public origin must not be null");
            final String normalized = SecurityPrimitives.origin(value);
            if (normalized == null) {
                throw new IllegalArgumentException("Public origin must be an HTTP(S) origin");
            }
            this.publicOrigin = normalized;
            return this;
        }

        /**
         * Sets the browser tab title on every application page.
         * Empty text omits the element; null is rejected.
         *
         * @param value configuration value
         * @return this builder
         */
        public Builder setTitle(final String value) {
            Objects.requireNonNull(value, "Title must not be null");
            this.title = value;
            return this;
        }

        /**
         * Sets the public favicon url on every application page.
         * Use a root-relative path or an absolute HTTP(S) URL. Empty text omits the icon.
         *
         * @param value configuration value
         * @return this builder
         */
        public Builder setFaviconUrl(final String value) {
            Objects.requireNonNull(value, "FaviconUrl must not be null");
            if (!value.isEmpty()) {
                final URI uri = URI.create(value);
                final boolean local = value.startsWith("/") && !value.startsWith("//")
                    && uri.getRawAuthority() == null;
                final boolean remote = ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null;
                if ((!local && !remote) || value.contains("\\")) {
                    throw new IllegalArgumentException(
                        "Favicon must be a public HTTP(S) URL or path"
                    );
                }
            }
            this.faviconUrl = value;
            return this;
        }

        /**
         * Sets the search result description on every application page.
         * Empty text omits the element; null is rejected.
         *
         * @param value configuration value
         * @return this builder
         */
        public Builder setDescription(final String value) {
            Objects.requireNonNull(value, "Description must not be null");
            this.description = value;
            return this;
        }

        /**
         * Sets the crawler indexing directives on every application page.
         * Empty text omits the element; null is rejected.
         *
         * @param value configuration value
         * @return this builder
         */
        public Builder setRobots(final String value) {
            Objects.requireNonNull(value, "Robots must not be null");
            this.robots = value;
            return this;
        }

        /**
         * Sets the document language tag on every application page.
         * Use a language tag such as en or ru-RU; the default is en.
         *
         * @param value configuration value
         * @return this builder
         */
        public Builder setLanguage(final String value) {
            Objects.requireNonNull(value, "Language must not be null");
            if (!value.matches("[a-zA-Z]{2,8}(-[a-zA-Z0-9]{1,8})*")) {
                throw new IllegalArgumentException("Invalid document language tag");
            }
            this.language = value;
            return this;
        }

        /**
         * Creates a builder initialized with framework defaults.
         */
        public Builder() {
        }

        /**
         * Sets the maximum lifetime of an inactive browser client.
         *
         * @param value lifetime in milliseconds
         * @return this builder
         */
        public Builder setClientLifetime(final long value) {
            if (value < 1) {
                throw new IllegalArgumentException("Client lifetime must be positive");
            }
            this.clientLifetime = value;
            return this;
        }

        /**
         * Sets the root directory for public application files.
         *
         * @param value public-file root
         * @return this builder
         */
        public Builder setWwwRoot(final String value) {
            Objects.requireNonNull(value, "WWW root must not be null");
            if (value.isBlank()) {
                throw new IllegalArgumentException("WWW root must not be empty");
            }
            this.wwwRoot = value;
            return this;
        }

        /**
         * Sets the HTTP or HTTPS listener port.
         *
         * @param value port in the range {@code 0..65535}
         * @return this builder
         */
        public Builder setPort(final int value) {
            if (value < 0 || value > 65535) {
                throw new IllegalArgumentException("Port must be between 0 and 65535");
            }
            this.port = value;
            return this;
        }

        /**
         * Sets the local listener address.
         *
         * @param value address to bind
         * @return this builder
         */
        public Builder setBindAddress(final InetAddress value) {
            this.bindAddress = Objects.requireNonNull(
                value,
                "Bind address must not be null"
            );
            return this;
        }

        /**
         * Sets the maximum number of concurrently processed connections.
         *
         * @param value positive worker limit
         * @return this builder
         */
        public Builder setMaxWorkers(final int value) {
            if (value < 1) {
                throw new IllegalArgumentException("Maximum worker count must be positive");
            }
            this.maxWorkers = value;
            return this;
        }

        /**
         * Enables HTTPS using the supplied immutable configuration.
         *
         * @param value SSL/TLS configuration
         * @return this builder
         */
        public Builder setSslOptions(final SslOptions value) {
            this.sslOptions = Objects.requireNonNull(
                value,
                "SSL options must not be null"
            );
            return this;
        }

        /**
         * Sets the binary upload chunk size. The HTTP server budgets the multipart envelope
         * separately. A complete file may be smaller than the chunk size.
         *
         * @param value positive chunk size in bytes
         * @return this builder
         */
        public Builder setChunkSize(final int value) {
            if (value < 1) {
                throw new IllegalArgumentException("Upload chunk size must be positive");
            }
            if (value > WebServerDefaults.MAX_FILE_SIZE) {
                throw new IllegalArgumentException(
                    "Upload chunk size exceeds the HTTP multipart limit"
                );
            }
            this.chunkSize = value;
            return this;
        }

        /**
         * Sets the maximum size of one complete uploaded file.
         *
         * @param value non-negative file size limit in bytes
         * @return this builder
         */
        public Builder setMaxFileSize(final int value) {
            if (value < 0) {
                throw new IllegalArgumentException("Maximum upload file size must not be negative");
            }
            this.maxFileSize = value;
            return this;
        }

        /**
         * @param limits immutable upload budgets and private storage directory
         * @return this builder
         */
        public Builder setUploadLimits(final com.kniazkov.widgets.common.UploadLimits limits) {
            this.uploadLimits = java.util.Objects.requireNonNull(limits);
            return this;
        }


        /**
         * Enables or disables browser and server debug logging.
         *
         * @param value debug flag
         * @return this builder
         */
        public Builder setDebug(final boolean value) {
            this.debug = value;
            return this;
        }

        /**
         * Binds subsequent HTTP and WebSocket requests for each browser document to the
         * same direct network address that created the document. Off by default.
         *
         * @param value whether to require address equality
         * @return this builder
         */
        public Builder setBindPageToRemoteAddress(final boolean value) {
            this.bindPageToRemoteAddress = value;
            return this;
        }

        /**
         * Adds a browser font whose stylesheet will be connected at startup.
         *
         * @param value external font configuration
         * @return this builder
         */
        public Builder addFont(final WebFont value) {
            this.webFonts.add(Objects.requireNonNull(
                value,
                "Web font must not be null"
            ));
            return this;
        }

        /**
         * Builds an immutable snapshot of the current values.
         *
         * @return application options
         */
        public Options build() {
            return new Options(this);
        }

        /**
         * Registers a protected resource mount. The prefix cannot overlap another mount or
         * own a registered page or framework route.
         * @param source configured GET mount
         * @return this builder
         */
        public Builder addProtectedResourceSource(final ProtectedResourceSource source) {
            Objects.requireNonNull(source, "source");
            for (final ProtectedResourceSource existing : this.protectedResources) {
                if (overlaps(existing.prefix(), source.prefix())) {
                    throw new IllegalArgumentException("Protected resource mounts overlap");
                }
            }
            this.protectedResources.add(source);
            return this;
        }

        /**
         * Registers a public static subtree. Longest matching prefix wins; a missing file
         * never falls back to another mount or wwwRoot. Framework resources and pages win.
         *
         * @param source explicit directory or classpath source
         * @return this builder
         */
        public Builder addStaticSource(final StaticSource source) {
            Objects.requireNonNull(source, "source");
            for (final StaticSource existing : this.staticSources) {
                if (existing.getPrefix().equals(source.getPrefix())) {
                    throw new IllegalArgumentException("Duplicate static URL prefix");
                }
            }
            this.staticSources.add(source);
            return this;
        }
    }
}
