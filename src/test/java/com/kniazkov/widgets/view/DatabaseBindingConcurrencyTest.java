/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.widgets.db.Database;
import com.kniazkov.widgets.db.Field;
import com.kniazkov.widgets.db.Schema;
import com.kniazkov.widgets.db.ValueType;
import com.kniazkov.widgets.db.query.Query;
import com.kniazkov.widgets.model.Binding;
import com.kniazkov.widgets.model.IntegerModel;
import com.kniazkov.widgets.model.StringModel;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Reproduces the production lock inversion using only published Widgets APIs.
 * The database publishes a live-query callback while another thread waits for it.
 */
public final class DatabaseBindingConcurrencyTest {
    /**
     * Removing repeated validation from a typed lookup must not weaken public casts.
     */
    @Test
    public void publicPropertyCastsStillRejectWrongTypes() {
        final IntegerModel model = new IntegerModel(1);
        try (Binding<Integer> binding = new Binding<>(model, value -> { })) {
            assertThrows(IllegalArgumentException.class, () -> Property.TEXT.cast(model));
            assertThrows(IllegalArgumentException.class, () -> Property.TEXT.cast(binding));
        }
    }

    /**
     * Read, rebind and close must allow the database callback to finish.
     */
    @Test(timeout = 30000)
    public void databaseCallbacksCanDetachRebindAndClose() throws Exception {
        for (final String operation : List.of("read", "rebind", "close", "retire")) {
            for (int repetition = 0; repetition < 10; repetition++) {
                exercise(operation);
            }
        }
    }

    /**
     * @param operation operation blocked behind database notification
     * @throws Exception on failed synchronization
     */
    private static void exercise(final String operation) throws Exception {
        final Field<String> field = new Field<>(ValueType.STRING, "name");
        final Database database = Database.builder().store("items", Schema.of(field)).build();
        final var store = database.getStore("items");
        final var draft = store.createDraft();
        draft.model(field).setData("before");
        final var row = draft.commit();
        final TextWidget text = new TextWidget();
        text.setTextModel(row.model(field));
        final Section panel = new Section(text);
        final Binding<String> binding = new Binding<>(row.model(field), value -> { });
        final CountDownLatch callbackEntered = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread reader = Thread.ofPlatform().name("binding-reader").daemon().unstarted(() -> {
            try {
                switch (operation) {
                    case "read" -> assertEquals("after", text.getText());
                    case "rebind" -> text.setTextModel(new StringModel("reader"));
                    case "close" -> binding.close();
                    case "retire" -> text.retire();
                    default -> throw new AssertionError(operation);
                }
            } catch (final Throwable error) {
                failure.compareAndSet(null, error);
            }
        });
        final var view = store.query(Query.all());
        final var subscription = view.subscribe(change -> {
            callbackEntered.countDown();
            try {
                final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                for (Thread.State state = reader.getState(); state != Thread.State.WAITING;
                        state = reader.getState()) {
                    assertFalse("Reader terminated before database wait",
                        state == Thread.State.TERMINATED);
                    assertTrue("Reader did not wait for database", System.nanoTime() < deadline);
                    Thread.yield();
                }
                switch (operation) {
                    case "read" -> panel.remove(text);
                    case "rebind" -> text.setTextModel(new StringModel("callback"));
                    case "close" -> binding.close();
                    case "retire" -> text.retire();
                    default -> throw new AssertionError(operation);
                }
            } catch (final Throwable error) {
                failure.compareAndSet(null, error);
            }
        });
        final Thread writer = Thread.ofPlatform().name("binding-writer").daemon().start(() -> {
            try {
                row.model(field).setData("after");
            } catch (final Throwable error) {
                failure.compareAndSet(null, error);
            }
        });
        assertTrue("No database callback", callbackEntered.await(3, TimeUnit.SECONDS));
        reader.start();
        reader.join(4000);
        writer.join(4000);
        assertFalse(operation + ": reader deadlocked", reader.isAlive());
        assertFalse(operation + ": writer deadlocked", writer.isAlive());
        if (failure.get() != null) {
            throw new AssertionError(operation, failure.get());
        }
        if (operation.equals("rebind")) {
            assertEquals("callback", text.getText());
        }
        subscription.close();
        binding.close();
        text.retire();
        database.close();
    }
}
