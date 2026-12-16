/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Page;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.view.Link;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextWidget;
import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Uses a transport peer for a private diagnostic without displaying the raw address.
 */
public final class PeerAddressExample {
    /**
     * Prevents construction of the standalone example.
     */
    private PeerAddressExample() {
    }

    /**
     * Starts the demonstration on IPv4 loopback only.
     * @param args optional listen port followed by an optional binding flag
     * @throws UnknownHostException if the loopback literal cannot be read
     */
    public static void main(final String[] args) throws UnknownHostException {
        final int port = args.length == 0 ? 18489 : Integer.parseInt(args[0]);
        final Application app = new Application(page("Home", "Open details", "/details"));
        app.addPage("details", page("Details", "Back to home", "/"));
        Server.start(app, new Options.Builder().setPort(port)
            .setBindPageToRemoteAddress(args.length > 1 && Boolean.parseBoolean(args[1]))
            .setBindAddress(InetAddress.getByName("127.0.0.1")).build());
    }

    /**
     * @param title public page label
     * @param link public navigation label
     * @param href internal navigation target
     * @return the demonstration page, without address serialization
     */
    private static Page page(final String title, final String link, final String href) {
        return (root, context) -> {
            /*
             * This is a diagnostic only, never proof of user identity or administrative access.
             */
            final boolean local = context.getRemoteAddress()
                .map(InetAddress::isLoopbackAddress).orElse(false);
            root.add(new Section(new TextWidget(title)));
            root.add(new Section(new TextWidget(local
                ? "Local transport peer confirmed." : "Transport peer was not local.")));
            root.add(new Section(new Link(link, href)));
        };
    }
}
