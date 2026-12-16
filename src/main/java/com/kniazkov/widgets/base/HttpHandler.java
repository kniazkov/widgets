/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import com.kniazkov.json.JsonObject;
import com.kniazkov.json.JsonElement;
import com.kniazkov.json.JsonArray;
import com.kniazkov.widgets.common.RMId;
import com.kniazkov.widgets.common.UploadProtocol;
import com.kniazkov.webserver.ContentType;
import com.kniazkov.webserver.Environment;
import com.kniazkov.webserver.HttpMethod;
import com.kniazkov.webserver.HttpStatus;
import com.kniazkov.webserver.Request;
import com.kniazkov.webserver.Response;
import com.kniazkov.webserver.ResponseFactory;
import com.kniazkov.webserver.ResponseCookie;
import com.kniazkov.webserver.SameSite;
import com.kniazkov.webserver.ServerException;
import com.kniazkov.webserver.UploadedFile;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP handler that routes incoming requests to appropriate action handlers
 * or serves static resources (HTML, JS, CSS, images).
 */
final class HttpHandler implements com.kniazkov.webserver.Handler {
    /**
     * Logger.
     */
    private static final Logger LOGGER = Logger.getLogger(HttpHandler.class.getName());

    /**
     * Entity tags may contain commas; splitting a header on commas is not sufficient.
     */
    private static final Pattern ENTITY_TAG = Pattern.compile(
        "(?:W/)?\"[\\x21\\x23-\\x7e\\x80-\\xff]*\"");

    /**
     * Application.
     */
    private final Application application;

    /**
     * Various options.
     */
    private final Options options;

    /**
     * Constructs an HTTP handler that binds application-specific logic to supported actions.
     *
     * @param application the web application
     * @param options configuration options
     */
    HttpHandler(final Application application, final Options options) {
        this.application = application;
        this.options = options;
    }

    /**
     * Wraps the manifest-listed runtime sources in one lexical scope per history entry.
     * No dynamic evaluation or browser-global widget registry is required.
     *
     * @return page runtime factory source
     * @throws IOException if a bundled script cannot be read
     */
    private String pageRuntime() throws IOException {
        final String code = BrowserScripts.pageRuntime();
        return this.options.isDebug() ? code : code.replaceAll(
            "\\blog\\([^;]*\\)\\s*;", "/* $0 */"
        );
    }

    @Override
    public Response handle(final Request request, final Environment environment)
            throws ServerException {
        if (this.application.isClosed()) {
            return environment.getResponseFactory().custom(HttpStatus.SERVICE_UNAVAILABLE,
                ContentType.TEXT_PLAIN, new byte[0])
                .setHeader("Cache-Control", "no-store").build();
        }
        try {
            return this.route(request, environment);
        } catch (final ProtocolAccessException denied) {
            final JsonObject result = new JsonObject();
            result.addBoolean(denied.responseKey(), true);
            return environment.getResponseFactory().custom(HttpStatus.FORBIDDEN,
                ContentType.APPLICATION_JSON, result.toString().getBytes(StandardCharsets.UTF_8))
                .setHeader("Cache-Control", "no-store").build();
        } catch (final ServerException | RuntimeException | Error failure) {
            LOGGER.log(Level.SEVERE, "Widgets HTTP request failed; "
                + RequestDiagnostics.describe(request), failure);
            throw failure;
        }
    }

    /**
     * Routes a request inside the shared logging boundary.
     *
     * @param request HTTP request
     * @param environment response environment
     * @return response
     * @throws ServerException if request processing fails
     */
    private Response route(final Request request, final Environment environment)
            throws ServerException {
        final ResponseFactory responses = environment.getResponseFactory();
        final HttpMethod method = request.getHeaders().getMethod();
        final String requestPath = request.getPath().getPath();
        final ProtectedResourceSource mount = this.options.protectedResource(requestPath);
        if (mount != null) {
            return protectedResource(request, responses, method, requestPath, mount);
        }
        final Map<String, String> parameters = flatten(
            method == HttpMethod.POST ? request.getForm() : request.getQuery()
        );

        /*
         * Handle action requests: /?action=...
         */
        final boolean rootAction = method == HttpMethod.GET
            && "/".equals(requestPath)
            && parameters.containsKey("action");
        if (method == HttpMethod.POST || rootAction) {
            final String action = parameters.get("action");
            if (action == null) {
                final String requestId = UUID.randomUUID().toString();
                LOGGER.warning("Widgets action request rejected: missing action; requestId="
                    + requestId + " " + RequestDiagnostics.describe(request));
                return responses.custom(HttpStatus.NOT_FOUND, ContentType.TEXT_PLAIN, new byte[0])
                    .setHeader("X-Widgets-Request-Id", requestId)
                    .setHeader("Cache-Control", "no-store").build();
            }
            if (method != HttpMethod.POST) {
                return responses.custom(HttpStatus.METHOD_NOT_ALLOWED, ContentType.TEXT_PLAIN,
                    new byte[0]).setHeader("Allow", "POST")
                    .setHeader("Cache-Control", "no-store").build();
            }
            final ChannelAccess access = this.authorize(request);
            parameters.remove("updateEpoch");
            final String updateEpoch = ProtocolSecurity.header(request, "X-Widgets-Update-Epoch");
            if (updateEpoch != null) {
                parameters.put("updateEpoch", updateEpoch);
            }
            final JsonElement result;
            try {
                switch (action) {
                    case "upload chunk":
                        result = this.handleUploadChunk(request, parameters, access);
                        break;
                    case "report error":
                        this.application.reportBrowserError(parameters, access);
                        result = new JsonObject();
                        break;
                    case "new instance":
                        result = new CreateClient(this.application, access,
                            request.getRemoteAddress()).process(parameters);
                        break;
                    case "synchronize":
                        result = new Synchronize(this.application, access).process(parameters);
                        break;
                    case "kill":
                        result = new KillClient(this.application, access).process(parameters);
                        break;
                    default:
                        return responses.custom(HttpStatus.NOT_FOUND, ContentType.TEXT_PLAIN,
                            new byte[0]).setHeader("Cache-Control", "no-store").build();
                }
            } catch (final ProtocolAccessException denied) {
                throw denied;
            } catch (final RuntimeException failure) {
                LOGGER.log(Level.SEVERE, "Widgets HTTP request failed; "
                    + RequestDiagnostics.describe(request), failure);
                return responses.custom(HttpStatus.INTERNAL_SERVER_ERROR,
                    ContentType.APPLICATION_JSON,
                    "{\"clientError\":true}".getBytes(StandardCharsets.UTF_8))
                    .setHeader("X-Widgets-Protocol-Error", "application")
                    .setHeader("Cache-Control", "no-store").build();
            }
            return responses.fromJson(result.toString())
                .setHeader("X-Widgets-Protocol-Version", ReleaseInfo.httpProtocol())
                .setHeader("Cache-Control", "no-store").build();
        }

        final String address;
        final boolean replaceAddress;

        if (this.application.hasPage(requestPath)) {
            /*
                For all pages of the project, we actually load the same index.html page, replacing
                the target page address in it, which is sent to the server when a new client
                is initialized.
             */
            address = "/index.html";
            replaceAddress = true;
        } else {
            address = requestPath;
            replaceAddress = false;
        }

        final BrowserSession session = replaceAddress
            ? this.application.bootstrapSession(ProtocolSecurity.cookie(request, this.options))
            : null;
        final int dot = address.lastIndexOf('.');
        final ContentType contentType = ContentType.fromExtension(
            dot > address.lastIndexOf('/') ? address.substring(dot + 1) : "");
        final boolean removeLogs = contentType == ContentType.TEXT_JAVASCRIPT && !options.isDebug();

        final List<String> builds = request.getQuery().get("widgets-build");
        if (!replaceAddress && isBundledWebResource(address) && builds != null
                && (builds.size() != 1 || !ReleaseInfo.buildId().equals(builds.get(0)))) {
            return responses.custom(HttpStatus.NOT_FOUND, ContentType.TEXT_PLAIN,
                "Widgets bundle changed; reload the page".getBytes(StandardCharsets.UTF_8))
                .setHeader("Cache-Control", "no-store").build();
        }

        try {
            final java.util.Optional<PublicDocument> document = replaceAddress
                ? this.application.publicDocument(requestPath, parameters)
                : java.util.Optional.empty();
            final URL url = isBundledWebResource(address)
                ? getClass().getResource(address)
                : null;
            final byte[] data;

            if ("/scripts/page-runtime.js".equals(address)) {
                data = this.pageRuntime().getBytes(StandardCharsets.UTF_8);
            } else if (url != null) {
                try (InputStream in = url.openStream();
                        ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    byte[] tmp = new byte[4096];
                    int count;
                    while ((count = in.read(tmp)) >= 0) {
                        buffer.write(tmp, 0, count);
                    }
                    if (replaceAddress || removeLogs) {
                        String code = buffer.toString(StandardCharsets.UTF_8);
                        if (replaceAddress) {
                            final JsonArray addresses = new JsonArray();
                            for (final String path : this.application.getPageAddresses()) {
                                addresses.addString(path);
                            }
                            final JsonObject obj = new JsonObject();
                            for (final Map.Entry<String, String> entry : parameters.entrySet()) {
                                obj.addString(entry.getKey(), entry.getValue());
                            }
                            code = code
                                .replace("__SHARED_SCRIPTS__", BrowserScripts.sharedTags())
                                .replace("__PROTOCOL_CSRF__", session.csrf())
                                .replace("__PROTOCOL_SESSION__", session.getId().toString())
                                .replace("{sessionId}", UUID.randomUUID().toString())
                                .replace("{address}", requestPath)
                                .replace("{data}", escapeInlineScriptData(obj.toString()))
                                .replace("__PAGE_ADDRESSES__",
                                    escapeInlineScriptData(addresses.toString()))
                                .replace(
                                    "__UPLOAD_CHUNK_SIZE__",
                                    Integer.toString(this.options.getChunkSize())
                                )
                                .replace(
                                    "__MAX_UPLOAD_FILE_SIZE__",
                                    Integer.toString(this.options.getMaxFileSize())
                                )
                                .replace(
                                    "__WEB_FONT_STYLESHEETS__",
                                    webFontStylesheets(this.options)
                                );
                        }
                        if (removeLogs) {
                            code = code.replaceAll(
                                "\\blog\\([^;]*\\)\\s*;",
                                "/* $0 */"
                            );
                        }
                        if (replaceAddress) {
                            code = code.replaceAll(
                                "(src|href)=\"(/scripts/[^\"]+\\.js|/style\\.css)\"",
                                "$1=\"$2?widgets-build=" + ReleaseInfo.buildId() + "\"");
                            final String head = documentHead(this.options, document.isEmpty())
                                + document.map(PublicDocument::head).orElse("");
                            final String content = document.map(value ->
                                "<div id=\"widgets-initial\" class=\"widgets-page\">"
                                    + value.html() + "</div>").orElse("");
                            code = java.util.regex.Pattern.compile(
                                "__DOCUMENT_LANGUAGE__|__DOCUMENT_HEAD__|__PUBLIC_CONTENT__"
                                    + "|__SITE_METADATA__")
                                .matcher(code).replaceAll(match -> Matcher.quoteReplacement(
                                    switch (match.group()) {
                                        case "__DOCUMENT_LANGUAGE__" -> this.options.getLanguage();
                                        case "__DOCUMENT_HEAD__" -> head;
                                        case "__SITE_METADATA__" -> escapeInlineScriptData(
                                            siteMetadata(this.options).toString());
                                        default -> content;
                                    }));
                        }
                        data = code.getBytes(StandardCharsets.UTF_8);
                    } else {
                        data = buffer.toByteArray();
                    }
                }
            } else {
                StaticSource selected = null;
                for (final StaticSource source : this.options.getStaticSources()) {
                    if (source.matches(requestPath) && (selected == null
                            || source.getPrefix().length() > selected.getPrefix().length())) {
                        selected = source;
                    }
                }
                data = selected == null
                    ? StaticSource.readDirectory(Paths.get(this.options.getWwwRoot()),
                        requestPath.substring(1))
                    : selected.read(requestPath);
            }

            if (replaceAddress) {
                /*
                 * Page bootstrap contains a new session and request-specific parameters.
                 */
                return responses.custom(HttpStatus.OK, contentType, data)
                    .setHeader("X-Widgets-Build", ReleaseInfo.buildId())
                    .setHeader("X-Widgets-Release", ReleaseInfo.version())
                    .setCookie(new ResponseCookie.Builder(ProtocolSecurity.cookieName(this.options),
                        session.credential()).setPath("/").setHttpOnly(true)
                        .setSecure(ProtocolSecurity.secureCookie(this.options))
                        .setSameSite(SameSite.STRICT).build())
                    .setHeader("Cache-Control", "no-store").build();
            }
            final byte[] served = contentType == ContentType.TEXT_JAVASCRIPT
                ? new String(data, StandardCharsets.UTF_8).replace("__WIDGETS_BUILD__",
                    ReleaseInfo.buildId()).getBytes(StandardCharsets.UTF_8) : data;
            final String hash = StaticSource.contentHash(served);
            final List<String> versions = request.getQuery().get("widgets-version");
            if (versions != null && (versions.size() != 1 || !hash.equals(versions.get(0)))) {
                /*
                 * Never publish changed bytes under an old immutable URL.
                 */
                return responses.custom(HttpStatus.NOT_FOUND, ContentType.TEXT_PLAIN, new byte[0])
                    .setHeader("Cache-Control", "no-store").build();
            }
            final String tag = "\"" + hash + "\"";
            final boolean unchanged = matchesEntityTag(request, tag);
            return responses.custom(unchanged ? HttpStatus.NOT_MODIFIED : HttpStatus.OK,
                contentType, unchanged ? new byte[0] : served)
                .setHeader("ETag", tag)
                .setHeader("Cache-Control", versions == null ? "private, no-cache"
                    : "private, max-age=31536000, immutable")
                .setHeader("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(
                    ZonedDateTime.now(ZoneOffset.UTC)))
                .build();

        } catch (final SecurityException error) {
            return responses.forbidden();
        } catch (final IOException error) {
            LOGGER.log(
                Level.SEVERE,
                "File not found or cannot be read: '" + requestPath + "'",
                error
            );
        }

        /*
         * Resource not found
         */
        return responses.notFound();
    }

    /**
     * Serves one protected GET without entering the public static cache or page pipeline.
     * @param request current HTTP request
     * @param responses response factory
     * @param method request method
     * @param path decoded request path
     * @param mount selected protected mount
     * @return response with no-store, including errors
     * @throws ServerException if the response cannot be constructed
     */
    private static Response protectedResource(final Request request,
            final ResponseFactory responses, final HttpMethod method, final String path,
            final ProtectedResourceSource mount) throws ServerException {
        if (method != HttpMethod.GET) {
            return responses.custom(HttpStatus.METHOD_NOT_ALLOWED, ContentType.TEXT_PLAIN,
                new byte[0]).setHeader("Allow", "GET").setHeader("Cache-Control", "no-store")
                .build();
        }
        try {
            final Optional<ProtectedResourceSource.Resource> found =
                mount.resolve(path, request.getRemoteAddress());
            if (found.isEmpty()) {
                return responses.custom(HttpStatus.NOT_FOUND, ContentType.TEXT_PLAIN, new byte[0])
                    .setHeader("Cache-Control", "no-store").build();
            }
            final ProtectedResourceSource.Resource resource = found.get();
            /*
             * Close before returning the response, even if the application stream fails.
             */
            final byte[] bytes;
            try (InputStream stream = resource.stream()) {
                bytes = stream.readAllBytes();
            }
            return responses.custom(HttpStatus.OK, resource.type(), bytes)
                .setHeader("Cache-Control", "no-store")
                .setHeader("X-Content-Type-Options", "nosniff").build();
        } catch (final IOException | RuntimeException failure) {
            /*
             * Do not expose application exceptions, lookup keys or filesystem paths.
             */
            LOGGER.warning("Protected resource could not be served");
            return responses.custom(HttpStatus.INTERNAL_SERVER_ERROR, ContentType.TEXT_PLAIN,
                new byte[0]).setHeader("Cache-Control", "no-store").build();
        }
    }

    /**
     * Verifies common credentials before dispatch; the client owner is checked under its lock.
     * @param request protocol POST request
     * @return authenticated request context
     */
    private ChannelAccess authorize(final Request request) {
        if (!ProtocolSecurity.sameOrigin(request, this.options)) {
            throw new ProtocolAccessException(false);
        }
        final BrowserSession session = this.application.browserSession(
            ProtocolSecurity.cookie(request, this.options));
        if (session == null) {
            throw new ProtocolAccessException(true);
        }
        final String documentSession = ProtocolSecurity.header(request, "X-Widgets-Session");
        if (documentSession == null) {
            throw new ProtocolAccessException(false);
        }
        if (!session.getId().toString().equals(documentSession)) {
            /*
             * Another document rotated the shared cookie after logout. Reload this document
             * instead of treating its now-stale CSRF token as a permanently broken client.
             */
            throw new ProtocolAccessException(true);
        }
        if (!SecurityPrimitives.matches(session.csrf(), ProtocolSecurity.header(request,
                "X-Widgets-CSRF"))) {
            throw new ProtocolAccessException(false);
        }
        return new ChannelAccess(session, ProtocolSecurity.header(request, "X-Widgets-Channel"),
            ProtocolSecurity.header(request, "X-Widgets-Epoch"), request.getRemoteAddress());
    }

    /**
     * Performs weak If-None-Match comparison for an existing, readable GET resource.
     * Invalid lists are ignored rather than accidentally matching a tag inside them.
     * @param request request carrying zero or more conditional headers
     * @param tag current strong entity tag
     * @return whether the stored response can be reused
     */
    private static boolean matchesEntityTag(final Request request, final String tag) {
        final List<String> values = new java.util.ArrayList<>();
        request.getHeaders().getValues().forEach((name, items) -> {
            if ("If-None-Match".equalsIgnoreCase(name)) {
                values.addAll(items);
            }
        });
        final String value = String.join(",", values).trim();
        if ("*".equals(value)) {
            return true;
        }
        final Matcher matcher = ENTITY_TAG.matcher(value);
        int end = 0;
        boolean matched = false;
        while (matcher.find()) {
            final String separator = value.substring(end, matcher.start());
            if (!separator.matches("[ \\t,]*") || (end > 0 && !separator.contains(","))) {
                return false;
            }
            final String candidate = matcher.group();
            matched |= tag.equals(candidate.startsWith("W/") ? candidate.substring(2) : candidate);
            end = matcher.end();
        }
        return matched && value.substring(end).matches("[ \\t,]*");
    }

    /**
     * Validates and delivers one multipart binary upload chunk.
     *
     * @param request immutable web-server request
     * @param parameters flattened multipart fields
     * @param access verified transport credentials
     * @return serialized upload acknowledgement
     * @throws ServerException if the temporary upload data cannot be read
     */
    private JsonObject handleUploadChunk(
            final Request request,
            final Map<String, String> parameters, final ChannelAccess access)
            throws ServerException {
        final List<UploadedFile> files = request.getFiles().get("chunk");
        if (request.getFiles().size() != 1 || files == null || files.size() != 1) {
            return UploadProtocol.rejected();
        }
        final UploadedFile chunk = files.get(0);
        if (chunk.getSize() > this.options.getChunkSize()) {
            return UploadProtocol.chunkTooLarge(this.options.getChunkSize());
        }
        final String client = parameters.get("client");
        final String widget = parameters.get("widget");
        if (client == null || widget == null) {
            return UploadProtocol.rejected();
        }
        final RMId clientId = RMId.parse(client);
        final RMId widgetId = RMId.parse(widget);
        if (!clientId.isValid() || !widgetId.isValid()) {
            return UploadProtocol.rejected();
        }
        try {
            final int fileId = Integer.parseInt(parameters.get("fileId"));
            final int chunkIndex = Integer.parseInt(parameters.get("chunkIndex"));
            return this.application.uploadChunk(
                clientId,
                widgetId,
                fileId,
                chunkIndex,
                chunk.readAllBytes(),
                parameters.get("lastUpdate"),
                parameters.get("updateEpoch"),
                access
            );
        } catch (final NumberFormatException | NullPointerException ignored) {
            return UploadProtocol.rejected();
        }
    }

    /**
     * Preserves the 1.x last-value-wins form contract for repeated values in the 2.0 API.
     */
    private static Map<String, String> flatten(final Map<String, List<String>> source) {
        final Map<String, String> result = new TreeMap<>();
        for (final Map.Entry<String, List<String>> entry : source.entrySet()) {
            final List<String> values = entry.getValue();
            if (values != null && !values.isEmpty()) {
                result.put(entry.getKey(), values.get(values.size() - 1));
            }
        }
        return result;
    }
    /**
     * Escapes JSON before embedding it inside an HTML script element.
     *
     * @param json serialized JSON
     * @return equivalent JavaScript source that cannot start an HTML end tag
     */
    private static String escapeInlineScriptData(final String json) {
        return json.replace("<", "\\u003c");
    }

    /**
     * @param options site defaults independent of the initially requested page
     * @return metadata used when navigating away from the bootstrap page
     */
    private static JsonObject siteMetadata(final Options options) {
        final JsonObject result = new JsonObject();
        result.addString("title", options.getTitle());
        result.addString("description", options.getDescription());
        result.addString("robots", options.getRobots());
        return result;
    }

    /**
     * Builds escaped site metadata for the initial HTML response, before JavaScript runs.
     * Inserted last so template tokens and log-like text in metadata remain literal.
     *
     * @param options application options
     * @param siteTitle whether site title and description should be emitted
     * @return document head elements
     */
    private static String documentHead(final Options options, final boolean siteTitle) {
        final StringBuilder result = new StringBuilder();
        if (siteTitle && !options.getTitle().isEmpty()) {
            result.append("<title>").append(escapeHtmlAttribute(options.getTitle()))
                .append("</title>\n");
        }
        if (!options.getFaviconUrl().isEmpty()) {
            result.append("<link rel=\"icon\" href=\"")
                .append(escapeHtmlAttribute(options.getFaviconUrl())).append("\">\n");
        }
        if (siteTitle) {
            appendMeta(result, "description", options.getDescription());
        }
        appendMeta(result, "robots", options.getRobots());
        return result.toString();
    }

    /**
     * Appends a named meta element when its content is configured.
     *
     * @param result destination
     * @param name framework-controlled meta name
     * @param content plain text value
     */
    private static void appendMeta(final StringBuilder result, final String name,
            final String content) {
        if (!content.isEmpty()) {
            result.append("<meta name=\"").append(name).append("\" content=\"")
                .append(escapeHtmlAttribute(content)).append("\">\n");
        }
    }

    /**
     * Builds safe stylesheet links for the fonts registered in application options.
     * Duplicate URIs are emitted only once.
     *
     * @param options application options
     * @return HTML fragment for the document head
     */
    private static String webFontStylesheets(final Options options) {
        final Set<String> stylesheets = new LinkedHashSet<>();
        options.getWebFonts().forEach(font -> stylesheets.add(
            font.getStylesheetUri().toASCIIString()
        ));
        final StringBuilder result = new StringBuilder();
        for (final String stylesheet : stylesheets) {
            if (!result.isEmpty()) {
                result.append('\n').append("        ");
            }
            result.append("<link rel=\"stylesheet\" href=\"")
                .append(escapeHtmlAttribute(stylesheet))
                .append("\">");
        }
        return result.toString();
    }

    /**
     * Escapes a value before inserting it into a quoted HTML attribute.
     *
     * @param value source attribute value
     * @return escaped attribute value
     */
    private static String escapeHtmlAttribute(final String value) {
        return value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
            .replace("<", "&lt;")
            .replace(">", "&gt;");
    }

    /**
     * Returns whether the path identifies a bundled public web resource.
     *
     * @param address requested classpath address
     * @return true if the resource belongs to the public web bundle
     */
    private static boolean isBundledWebResource(final String address) {
        return "/index.html".equals(address)
            || "/style.css".equals(address)
            || address.startsWith("/scripts/")
            || address.startsWith("/fonts/");
    }

}
