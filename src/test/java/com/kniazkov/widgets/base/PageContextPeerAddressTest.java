/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextWidget;
import java.net.InetAddress;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Checks the HTTP transport peer with real local TCP connections rather than a mock Request.
 */
public class PageContextPeerAddressTest {
    /**
     * Manually created PageContext remains useful without a transport.
     */
    @Test
    public void manualContextHasNoAssumedAddress() {
        assertTrue(new PageContext().getRemoteAddress().isEmpty());
    }

    /**
     * Different peer addresses and a reused browser/session/tab do not leak across requests.
     */
    @Test
    public void transportsOnlyTheCurrentSocketPeerToPageCreation() throws Exception {
        final InetAddress first = InetAddress.getByName("127.0.0.1");
        final InetAddress second = InetAddress.getByName("127.0.0.2");
        final var records = new LinkedBlockingQueue<Seen>();
        final var app = new Application(page("root", records));
        app.addPage("inside", page("inside", records));
        final var server = Server.start(app,
            new Options.Builder().setPort(0).setBindAddress(first).build());
        try {
            final int port = server.getPort();
            final var one = new ProtocolTestBrowser(port, first,
                "/inside?remoteAddress=192.0.2.3");
            final var two = new ProtocolTestBrowser(port, second, "/");
            assertEquals(200, one.bootstrap.statusCode());
            assertEquals(200, two.bootstrap.statusCode());
            assertFalse(one.bootstrap.body().contains(first.getHostAddress()));
            assertFalse(two.bootstrap.body().contains(second.getHostAddress()));
            final var oneOpen = create(one, one, null, "/inside");
            assertSeen(records, "inside", first);
            final var twoOpen = create(two, one, null, "/");
            assertSeen(records, "root", second);
            assertNotEquals(tab(oneOpen), tab(twoOpen));
            final var remembered = create(one, one, tab(oneOpen), "/");
            assertEquals(tab(oneOpen), tab(remembered));
            assertSeen(records, "root", first);
            final var next = create(two, one, tab(twoOpen), "/inside");
            assertEquals(tab(twoOpen), tab(next));
            assertSeen(records, "inside", second);
            create(one, one, tab(oneOpen), "/");
            assertSeen(records, "root", first);
        } finally {
            server.stop();
        }
    }

    /**
     * Moving to a different address does not reuse an open document's application context.
     */
    @Test
    public void bindsOnlyTheExistingDocumentWhenEnabled() throws Exception {
        final InetAddress first = InetAddress.getByName("127.0.0.1");
        final InetAddress second = InetAddress.getByName("127.0.0.2");
        final var records = new LinkedBlockingQueue<Seen>();
        final var app = new Application(page("root", records));
        final var server = Server.start(app, new Options.Builder().setPort(0)
            .setBindAddress(first).setBindPageToRemoteAddress(true).build());
        try {
            final int port = server.getPort();
            final var one = new ProtocolTestBrowser(port, first, "/");
            final var two = new ProtocolTestBrowser(port, second, "/");
            final var initial = create(one, one, null, "/");
            assertSeen(records, "root", first);
            final var wrongPeer = create(two, one, tab(initial), "/");
            assertTrue(wrongPeer.get("tabContextExpired").booleanValue());
            assertTrue(records.isEmpty());
            final var fresh = create(two, one, null, "/");
            assertSeen(records, "root", second);
            assertNotEquals(tab(initial), tab(fresh));
            assertEquals(tab(initial), tab(create(one, one, tab(initial), "/")));
            assertSeen(records, "root", first);
        } finally {
            server.stop();
        }
    }

    /**
     * @param name route label
     * @param records server-side observations
     * @return a page that never publishes the address in its widget tree
     */
    private static Page page(final String name, final LinkedBlockingQueue<Seen> records) {
        return (root, context) -> {
            records.add(new Seen(name, context.getRemoteAddress().orElseThrow(),
                context.parameters.get("remoteAddress")));
            root.add(new Section(new TextWidget("Public page")));
        };
    }

    /**
     * @param transport network client and its local source address
     * @param session browser credentials (intentionally shared across both peers)
     * @param tab existing document, or null for a fresh tab
     * @param address requested Widgets page
     * @return actual create-client response
     * @throws Exception if the HTTP exchange fails
     */
    private static JsonObject create(final ProtocolTestBrowser transport,
            final ProtocolTestBrowser session, final String tab, final String address)
            throws Exception {
        final Map<String, String> fields = new TreeMap<>(Map.of("action", "new instance",
            "address", address, "mobile", "false", "browserId", ProtocolTestBrowser.BROWSER_ID,
            "remoteAddress", "192.0.2.91", "clientBuild", ReleaseInfo.buildId(),
            "updateVersion", UpdateStream.VERSION, "updateCapability", UpdateStream.CAPABILITY));
        if (tab != null) {
            fields.put("tabId", tab);
        }
        final var headers = session.headers(null);
        headers.put("Forwarded", "for=192.0.2.31");
        headers.put("X-Forwarded-For", "192.0.2.32");
        headers.put("X-Real-IP", "192.0.2.33");
        final var response = transport.post(fields, headers);
        assertEquals(response.body(), 200, response.statusCode());
        assertFalse(response.body().contains("127.0.0.1"));
        assertFalse(response.body().contains("127.0.0.2"));
        assertFalse(response.body().contains("remoteAddress"));
        return ProtocolTestBrowser.json(response);
    }

    /**
     * @param records asynchronous page-creation observations
     * @param name expected route
     * @param peer expected real TCP address
     * @throws InterruptedException if awaiting an observation is interrupted
     */
    private static void assertSeen(final LinkedBlockingQueue<Seen> records, final String name,
            final InetAddress peer) throws InterruptedException {
        final Seen seen = records.poll(5, TimeUnit.SECONDS);
        assertNotNull(seen);
        assertEquals(new Seen(name, peer, "192.0.2.91"), seen);
    }

    /**
     * @param response Widgets create client response
     * @return public tab identifier
     */
    private static String tab(final JsonObject response) {
        return response.get("tabId").stringValue();
    }

    /**
     * Captured privately in the application, not copied into a widget or protocol response.
     *
     * @param page route label
     * @param peer remote socket address
     * @param parameter untrusted parameter of the same name
     */
    private record Seen(String page, InetAddress peer, String parameter) {
    }
}
