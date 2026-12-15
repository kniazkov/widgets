/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.db.Database;
import com.kniazkov.widgets.db.Draft;
import com.kniazkov.widgets.db.Field;
import com.kniazkov.widgets.db.LiveRecordPanel;
import com.kniazkov.widgets.db.Schema;
import com.kniazkov.widgets.db.Store;
import com.kniazkov.widgets.db.ValueType;
import com.kniazkov.widgets.db.persistence.NoPersistence;
import com.kniazkov.widgets.db.persistence.Persistence;
import com.kniazkov.widgets.db.query.Query;
import com.kniazkov.widgets.model.IntegerModel;
import com.kniazkov.widgets.view.Button;
import com.kniazkov.widgets.view.ImageWidget;
import com.kniazkov.widgets.view.Link;
import com.kniazkov.widgets.view.Panel;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextArea;
import com.kniazkov.widgets.view.TextWidget;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shows that the same live list update only scrolls readers who were already at the bottom.
 */
public final class PageTailExample {
    /**
     * Monotonic message number.
     */
    private static final Field<Integer> NUMBER = new Field<>(ValueType.INTEGER, "number");

    /**
     * Whether to include a late-loading illustration.
     */
    private static final Field<Boolean> IMAGE = new Field<>(ValueType.BOOLEAN, "image");

    /**
     * No instances.
     */
    private PageTailExample() {
    }

    /**
     * Opens a local example.
     *
     * @param args optional loopback port
     */
    public static void main(final String[] args) {
        final Application app = new Application((root, context) ->
            root.add(new Section(new Link("Open live thread", "/page-tail"))));
        install(app, new NoPersistence());
        final Options options = new Options.Builder()
            .setBindAddress(InetAddress.getLoopbackAddress())
            .setPort(args.length == 0 ? 8080 : Integer.parseInt(args[0])).build();
        Server.start(app, options);
    }

    /**
     * Installs one database-backed shared example page and its alternate route.
     *
     * @param app application that owns the database
     * @param persistence demo backend
     */
    public static void install(final Application app, final Persistence persistence) {
        final Database database = Database.builder().persistence(persistence)
            .store("messages", Schema.of(NUMBER, IMAGE)).build();
        try {
            final Store messages = database.getStore("messages");
            if (messages.getRecords().isEmpty()) {
                final var seed = new ArrayList<Draft>();
                for (int index = 1; index <= 56; index++) {
                    seed.add(message(messages, index, false));
                }
                database.commit(seed, List.of());
            }
            final var serial = new AtomicInteger(messages.getRecords().stream()
                .mapToInt(row -> row.model(NUMBER).getData()).max().orElse(0));
            final var view = messages.query(Query.all().orderBy(NUMBER.ascending()));
            app.addPage("page-tail", (root, context) -> {
                final TextWidget header = new TextWidget("Live thread");
                final Button append = new Button("Append messages");
                append.onClick(event -> {
                    final int last = serial.addAndGet(3);
                    database.commit(List.of(message(messages, last - 2, false),
                        message(messages, last - 1, false),
                        message(messages, last, false)), List.of());
                });
                final Button image = new Button("Append a picture");
                image.onClick(event -> message(messages, serial.incrementAndGet(), true).commit());
                final Button showHeader = new Button("Show thread start");
                showHeader.onClick(event -> root.scrollIntoView(header));
                root.add(new Section(header, append, image, showHeader,
                    new Link("Leave live thread", "/page-tail-away")));
                final Panel list = new Panel();
                list.setAccessibleName("Thread messages");
                root.add(list);
                list.setFollowPageTail(!"off".equals(context.parameters.get("follow")));
                final var limit = new IntegerModel(LiveRecordPanel.SHOW_ALL);
                LiveRecordPanel.bind(list, view, limit, row -> {
                    final int number = row.model(NUMBER).getData();
                    final Section card = new Section(new TextWidget("Thread message " + number));
                    if (row.model(IMAGE).getData()) {
                        final ImageWidget picture = new ImageWidget("/house.png?post=" + number);
                        picture.setAlternativeText("Post picture");
                        card.add(picture);
                    }
                    return card;
                });
                final TextArea draft = new TextArea();
                draft.setAccessibleName("Reply draft");
                root.add(new Section(new TextWidget("Reply"), draft));
                if ("start".equals(context.parameters.get("anchor"))) {
                    root.scrollIntoView(header);
                }
            });
            app.addPage("page-tail-away", (root, context) ->
                root.add(new Section(new Link("Open live thread", "/page-tail?anchor=start"))));
            app.onClose(database::close);
        } catch (final RuntimeException | Error failure) {
            database.close();
            throw failure;
        }
    }

    /**
     * Builds a draft ready to commit to the shared list.
     *
     * @param messages store for the example
     * @param number message number
     * @param image whether the message has a picture
     * @return detached draft
     */
    private static Draft message(final Store messages, final int number, final boolean image) {
        final Draft result = messages.createDraft();
        result.model(NUMBER).setData(number);
        result.model(IMAGE).setData(image);
        return result;
    }
}
