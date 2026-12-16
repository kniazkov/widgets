/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.webserver.ContentType;
import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.ProtectedResourceSource;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.view.Button;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextWidget;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Loopback-only demonstration of a current access decision for one image URL.
 */
public final class ProtectedResourceExample {
    /**
     * Small PNG, kept outside public filesystem roots.
     */
    private static final byte[] IMAGE = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlE"
            + "QVR4nGMw2BDwHwAEdAIw5/8B5wAAAABJRU5ErkJggg==");

    /**
     * Static entry point.
     */
    private ProtectedResourceExample() {
    }

    /**
     * Starts a demo whose buttons change access to the same URL.
     * @param args optional local port, or 8080 when unspecified
     */
    public static void main(final String[] args) {
        final AtomicBoolean visible = new AtomicBoolean(true);
        final ProtectedResourceSource source = new ProtectedResourceSource("/protected",
            (key, peer) -> key.equals("sample.png") && visible.get()
                && peer.filter(InetAddress::isLoopbackAddress).isPresent()
                ? Optional.of(new ProtectedResourceSource.Resource(ContentType.IMAGE_PNG,
                    new ByteArrayInputStream(IMAGE)))
                : Optional.empty());
        final Application application = new Application((root, context) -> {
            final TextWidget state = new TextWidget(visible.get() ? "Visible" : "Hidden");
            final Button hide = new Button("Hide image");
            hide.onClick(event -> {
                visible.set(false);
                state.setText("Hidden");
            });
            final Button show = new Button("Show image");
            show.onClick(event -> {
                visible.set(true);
                state.setText("Visible");
            });
            root.add(new Section(new TextWidget("Image URL: /protected/sample.png")));
            root.add(new Section(state, hide, show));
        });
        final var server = Server.start(application, new Options.Builder()
            .setPort(args.length == 0 ? 8080 : Integer.parseInt(args[0]))
            .setBindAddress(InetAddress.getLoopbackAddress())
            .addProtectedResourceSource(source).build());
        System.out.println("Protected image demo port: " + server.getPort());
    }
}
