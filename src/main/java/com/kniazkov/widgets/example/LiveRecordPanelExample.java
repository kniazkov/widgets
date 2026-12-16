/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.db.DataRecord;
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
import com.kniazkov.widgets.view.InputField;
import com.kniazkov.widgets.view.Panel;
import com.kniazkov.widgets.view.RootWidget;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextWidget;
import java.net.InetAddress;
import java.util.List;

/**
 * Demonstrates one shared record order with independent page limits.
 */
public final class LiveRecordPanelExample {
    /**
     * Stable label displayed on each card.
     */
    private static final Field<String> LABEL = new Field<>(ValueType.STRING, "label");

    /**
     * Draft field shared by all visible instances of its record.
     */
    private static final Field<String> DRAFT = new Field<>(ValueType.STRING, "draft");

    /**
     * Sort key.
     */
    private static final Field<Integer> RANK = new Field<>(ValueType.INTEGER, "rank");

    /**
     * No instances.
     */
    private LiveRecordPanelExample() {
    }

    /**
     * Starts an in-memory demonstration on loopback.
     *
     * @param arguments optional local port; the default is 8080
     */
    public static void main(final String[] arguments) {
        final Options.Builder options = new Options.Builder()
            .setBindAddress(InetAddress.getLoopbackAddress());
        if (arguments.length > 0) {
            options.setPort(Integer.parseInt(arguments[0]));
        }
        Server.start(application(new NoPersistence()), options.build());
    }

    /**
     * Builds the demonstration with a supplied backend.
     *
     * @param persistence fresh demonstration storage
     * @return runnable application, owning the database lifetime
     */
    public static Application application(final Persistence persistence) {
        final Database database = Database.builder().persistence(persistence)
            .store("cards", Schema.of(LABEL, DRAFT, RANK)).build();
        try {
            final Store cards = database.getStore("cards");
            if (cards.getRecords().isEmpty()) {
                database.commit(List.of(draft(cards, "A", 1), draft(cards, "B", 2),
                    draft(cards, "C", 3)), List.of());
            }
            final var view = cards.query(Query.all().orderBy(RANK.ascending()));
            final Application app = new Application((root, context) -> {
                final Panel visible = new Panel();
                visible.setAccessibleName("Visible records");
                final IntegerModel limit = new IntegerModel(2);
                root.add(new Section(new TextWidget(
                    "Open this page in two browsers and choose different limits.")));
                /*
                 * This field belongs to the page, unlike the editors bound to shared records.
                 */
                final InputField note = new InputField();
                note.setAccessibleName("Note for this page only");
                root.add(new Section(new TextWidget("Note for this page only: "), note));
                root.add(visible);
                final var binding = LiveRecordPanel.bind(visible, view, limit,
                    LiveRecordPanelExample::recordBlock);
                attachControls(root, database, cards, limit, binding);
            });
            app.onClose(database::close);
            return app;
        } catch (final RuntimeException | Error failure) {
            database.close();
            throw failure;
        }
    }

    /**
     * Adds local limit controls and two writes shared by both pages.
     *
     * @param root current page
     * @param database shared database
     * @param cards shared store
     * @param limit current page's limit
     * @param binding current page's binding
     */
    private static void attachControls(final RootWidget root, final Database database,
            final Store cards, final IntegerModel limit, final LiveRecordPanel binding) {
        final Button two = new Button("Show 2");
        two.onClick(event -> limit.setData(2));
        final Button three = new Button("Show 3");
        three.onClick(event -> limit.setData(3));
        final Button all = new Button("Show all");
        all.onClick(event -> limit.setData(LiveRecordPanel.SHOW_ALL));
        final Button change = new Button("Replace B with D and move C first");
        change.onClick(event -> applyBatch(database, cards));
        final Button prepend = new Button("Add a record at the front");
        prepend.onClick(event -> draft(cards, "New", -1).commit());
        final Button detach = new Button("Close this binding");
        detach.onClick(event -> {
            binding.close();
            detach.disable();
        });
        root.add(new Section(two, three, all, change, prepend, detach));
    }

    /**
     * Applies the initial demonstration transition at most once.
     *
     * @param database shared database
     * @param cards shared store
     */
    private static void applyBatch(final Database database, final Store cards) {
        final List<DataRecord> records = cards.getRecords();
        final DataRecord b = records.stream().filter(record -> record.model(LABEL).getData()
            .equals("B")).findFirst().orElse(null);
        if (b == null) {
            return;
        }
        final Draft c = records.stream().filter(record -> record.model(LABEL).getData()
            .equals("C")).findFirst().orElseThrow().edit();
        c.model(RANK).setData(0);
        database.commit(List.of(c, draft(cards, "D", 4)), List.of(b));
    }

    /**
     * @param record visible record with canonical field models
     * @return a fresh page-owned block
     */
    private static Section recordBlock(final DataRecord record) {
        final String label = record.model(LABEL).getData();
        final InputField input = new InputField();
        input.setAccessibleName("Draft for " + label);
        input.setTextModel(record.model(DRAFT));
        return new Section(new TextWidget(label), input);
    }

    /**
     * @param cards target store
     * @param label display label
     * @param rank sort key
     * @return uncommitted card
     */
    private static Draft draft(final Store cards, final String label, final int rank) {
        final Draft draft = cards.createDraft();
        draft.model(LABEL).setData(label);
        draft.model(RANK).setData(rank);
        return draft;
    }
}
