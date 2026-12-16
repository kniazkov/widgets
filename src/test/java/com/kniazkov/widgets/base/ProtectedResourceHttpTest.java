/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import com.kniazkov.webserver.ContentType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests the application policy through the real HTTP listener.
 */
public class ProtectedResourceHttpTest {
    /**
     * Independent public-files fixture.
     */
    @Rule
    public final TemporaryFolder files = new TemporaryFolder();

    /**
     * Tests fresh authorization, cache handling, cleanup and isolation from public routing.
     */
    @Test
    public void rechecksPolicyAndClosesEveryOwnedStream() throws Exception {
        final InetAddress loopback = InetAddress.getByName("127.0.0.1");
        final Path www = this.files.newFolder().toPath();
        Files.createDirectory(www.resolve("private"));
        Files.writeString(www.resolve("private/card"), "public fallback");
        Files.writeString(www.resolve("private-public.txt"), "public neighbor");
        final AtomicInteger visibility = new AtomicInteger(1);
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        final ProtectedResourceSource mount = new ProtectedResourceSource("/private",
            (key, peer) -> {
                assertEquals(loopback, peer.orElseThrow());
                calls.incrementAndGet();
                if (visibility.get() == 0 || !key.equals("card")) {
                    return Optional.empty();
                }
                opened.incrementAndGet();
                return Optional.of(new ProtectedResourceSource.Resource(ContentType.IMAGE_PNG,
                    new InputStream() {
                        /**
                         * Fixture payload.
                         */
                        private final InputStream data =
                            new ByteArrayInputStream(
                                "image bytes".getBytes(StandardCharsets.UTF_8));

                        @Override
                        public int read() throws IOException {
                            if (visibility.get() == 2) {
                                throw new IOException("internal private file");
                            }
                            return this.data.read();
                        }

                        @Override
                        public void close() throws IOException {
                            closed.incrementAndGet();
                            this.data.close();
                        }
                    }));
            });
        final Application application = BaseTestSupport.application((root, context) -> { });
        final Options options = new Options.Builder().setPort(0).setBindAddress(loopback)
            .setWwwRoot(www.toString()).addProtectedResourceSource(mount).build();
        final com.kniazkov.webserver.Server server = Server.start(application, options);
        try (HttpClient client = HttpClient.newHttpClient();
                HttpClient other = HttpClient.newHttpClient()) {
            final String url = "http://127.0.0.1:" + server.getPort();
            final HttpRequest card = HttpRequest.newBuilder(
                URI.create(url + "/private/card?widgets-version=old"))
                .header("If-None-Match", "*").header("X-Forwarded-For", "192.0.2.23")
                .GET().build();
            final HttpResponse<String> first = send(client, card, 200);
            assertEquals("image bytes", first.body());
            assertEquals("image/png", first.headers().firstValue("Content-Type").orElseThrow());
            visibility.set(0);
            assertEquals("", send(other, card, 404).body());
            assertEquals("", send(client, request(url, "/private/absent"), 404).body());
            visibility.set(1);
            assertEquals("image bytes", send(client, card, 200).body());
            visibility.set(2);
            assertEquals("", send(client, card, 500).body());
            assertEquals(5, calls.get());
            assertEquals(3, opened.get());
            assertEquals(opened.get(), closed.get());
            assertEquals("", send(client, request(url, "/private"), 404).body());
            final HttpRequest post = HttpRequest.newBuilder(URI.create(url + "/private/card"))
                .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertEquals("GET", send(client, post, 405).headers()
                .firstValue("Allow").orElseThrow());
            assertEquals(5, calls.get());
            assertEquals("public neighbor", client.send(request(url, "/private-public.txt"),
                HttpResponse.BodyHandlers.ofString()).body());
            for (final String path : new String[]{"/", "/style.css", "/scripts/page-runtime.js"}) {
                assertEquals(path, 200, client.send(request(url, path),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            assertThrows(IllegalArgumentException.class,
                () -> application.addPage("private/page", (root, context) -> { }));
        } finally {
            server.stop();
        }
    }

    /**
     * Rejects overlapping prefixes and pages without changing ordinary mounts.
     */
    @Test
    public void rejectsMountConflicts() throws IOException {
        for (final String prefix : new String[]{"/", "/scripts/secret", "/fonts", "/index.html",
                "/style.css", "/widgets-stream/files"}) {
            assertThrows(prefix, IllegalArgumentException.class, () -> empty(prefix));
        }
        final StaticSource publicSource = StaticSource.directory("/docs/child",
            this.files.newFolder().toPath());
        assertThrows(IllegalArgumentException.class, () -> new Options.Builder()
            .addStaticSource(publicSource).addProtectedResourceSource(empty("/docs")).build());
        assertThrows(IllegalArgumentException.class, () -> new Options.Builder()
            .addProtectedResourceSource(empty("/docs")).addStaticSource(publicSource).build());
        assertThrows(IllegalArgumentException.class, () -> new Options.Builder()
            .addProtectedResourceSource(empty("/docs/child"))
            .addProtectedResourceSource(empty("/docs")));
        final Application application = BaseTestSupport.application((root, context) -> { });
        application.addPage("docs/page", (root, context) -> { });
        try {
            assertThrows(IllegalArgumentException.class, () -> application.beginStart(
                new Options.Builder().addProtectedResourceSource(empty("/docs")).build()));
        } finally {
            application.close();
        }
    }

    /**
     * @return a resolver that always denies
     */
    private static ProtectedResourceSource empty(final String prefix) {
        return new ProtectedResourceSource(prefix, (key, peer) -> Optional.empty());
    }

    /**
     * @return GET request for the fixture
     */
    private static HttpRequest request(final String url, final String path) {
        return HttpRequest.newBuilder(URI.create(url + path)).GET().build();
    }

    /**
     * Checks invariant response headers for successful and unsuccessful protected requests.
     * @return received response
     */
    private static HttpResponse<String> send(final HttpClient client, final HttpRequest request,
            final int status) throws IOException, InterruptedException {
        final HttpResponse<String> response = client.send(request,
            HttpResponse.BodyHandlers.ofString());
        assertEquals(request.uri().toString(), status, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(response.headers().firstValue("ETag").isPresent());
        assertTrue(response.headers().firstValue("Location").isEmpty());
        return response;
    }
}
