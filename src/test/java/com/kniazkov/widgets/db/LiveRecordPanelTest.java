/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.db;

import com.kniazkov.widgets.db.query.Query;
import com.kniazkov.widgets.model.IntegerModel;
import com.kniazkov.widgets.view.InputField;
import com.kniazkov.widgets.view.Panel;
import com.kniazkov.widgets.view.RootWidget;
import com.kniazkov.widgets.view.Section;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.Test;

import static com.kniazkov.widgets.db.DatabaseTestSupport.ACTIVE;
import static com.kniazkov.widgets.db.DatabaseTestSupport.AGE;
import static com.kniazkov.widgets.db.DatabaseTestSupport.NAME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Identity, visibility and dispatcher safety of the live record panel binding.
 */
@SuppressWarnings("try")
public final class LiveRecordPanelTest {
    /**
     * Replay is idempotent; retained UUIDs reuse their original widget and model.
     */
    @Test
    public void reconcilesWholeSnapshotsWithoutRecreatingRetainedBlocks() {
        try (Database database = open()) {
            final Store store = database.getStore("cards");
            final DataRecord a = draft(store, "A", 1).commit();
            final DataRecord b = draft(store, "B", 2).commit();
            final DataRecord c = draft(store, "C", 3).commit();
            final DataRecord d = draft(store, "D", 4).commit();
            final ManualResults source = new ManualResults(List.of(a, b, c));
            final var page = new ViewPage(source, 3);
            page.queue.runAll();
            final Card oldA = page.card(0);
            final Card oldB = page.card(1);
            final Card oldC = page.card(2);
            final var aModel = oldA.input.getTextModel();
            source.publish(List.of(c, a, d));
            page.queue.runAll();
            assertEquals(List.of("C", "A", "D"), page.names());
            assertSame(oldC, page.card(0));
            assertSame(oldA, page.card(1));
            assertSame(aModel, page.card(1).input.getTextModel());
            assertTrue(oldB.isDisposed());
            assertEquals(4, page.created.get());
            oldA.input.setText("after reorder");
            assertEquals("after reorder", a.model(NAME).getData());

            source.publish(List.of(c, a, d));
            page.queue.runAll();
            assertEquals(4, page.created.get());
            assertSame(oldA, page.card(1));
            assertSame(oldC, page.card(0));

            final Card oldD = page.card(2);
            page.binding.close();
            page.binding.close();
            page.queue.runAll();
            assertEquals(1, source.detaches.get());
            assertTrue(oldA.isDisposed());
            assertTrue(oldC.isDisposed());
            assertTrue(oldD.isDisposed());
            assertEquals(0, page.panel.getChildCount());
            page.limit.setData(2);
            source.publish(List.of(d, c, b, a));
            page.queue.runAll();
            assertEquals(4, page.created.get());
        }
    }

    /**
     * Two page roots see one ordered query independently; only visible blocks are created.
     */
    @Test
    public void bindsSeparateLimitsAndDropsHiddenBlocks() {
        try (Database database = open()) {
            final Store store = database.getStore("cards");
            final DataRecord a = draft(store, "A", 1).commit();
            final DataRecord b = draft(store, "B", 2).commit();
            final DataRecord c = draft(store, "C", 3).commit();
            final LiveRecordSet source = store.query(
                Query.where(ACTIVE.is(true)).orderBy(AGE.ascending()));
            final var small = new ViewPage(source, 2);
            final var large = new ViewPage(source, 3);
            small.queue.runAll();
            large.queue.runAll();
            assertEquals(List.of("A", "B"), small.names());
            assertEquals(List.of("A", "B", "C"), large.names());
            final Card smallA = small.card(0);
            final Card largeA = large.card(0);
            final Card largeC = large.card(2);
            assertNotSame(smallA, largeA);

            final Draft move = c.edit();
            move.model(AGE).setData(0);
            database.commit(List.of(move, draft(store, "D", 4)), List.of(b));
            small.queue.runAll();
            large.queue.runAll();
            assertEquals(List.of("C", "A"), small.names());
            assertEquals(List.of("C", "A", "D"), large.names());
            assertSame(smallA, small.card(1));
            assertSame(largeA, large.card(1));
            assertSame(largeC, large.card(0));
            assertEquals(3, small.created.get());
            assertEquals(4, large.created.get());

            small.limit.setData(LiveRecordPanel.SHOW_ALL);
            small.queue.runAll();
            final Card smallD = small.card(2);
            assertEquals(List.of("C", "A", "D"), small.names());
            draft(store, "E", -1).commit();
            small.limit.setData(2);
            small.queue.runAll();
            large.queue.runAll();
            assertEquals(List.of("E", "C"), small.names());
            assertEquals(List.of("E", "C", "A"), large.names());
            assertTrue(smallD.isDisposed());
            assertTrue(smallA.isDisposed());
            assertSame(largeA, large.card(2));
            assertSame(a.model(NAME), large.card(2).input.getTextModel());

            small.root.closePage();
            small.queue.runAll();
            large.limit.setData(0);
            large.queue.runAll();
            assertEquals(List.of(), large.names());
            large.root.closePage();
            large.queue.runAll();
        }
    }

    /**
     * Older pending results cannot create a block after a newer snapshot removes it.
     */
    @Test
    public void coalescesQueuedSnapshotsAndLimitChangesBeforeReconciliation() {
        try (Database database = open()) {
            final Store store = database.getStore("cards");
            final DataRecord a = draft(store, "A", 1).commit();
            final DataRecord b = draft(store, "B", 2).commit();
            final ManualResults source = new ManualResults(List.of(a));
            final var page = new ViewPage(source, 0);
            source.publish(List.of(a, b));
            page.limit.setData(LiveRecordPanel.SHOW_ALL);
            source.publish(List.of(b));
            assertEquals(1, page.queue.tasks.size());
            page.queue.runAll();
            assertEquals(List.of("B"), page.names());
            assertEquals(1, page.created.get());
            page.root.closePage();
            page.queue.runAll();
            assertEquals(1, source.detaches.get());
        }
    }

    /**
     * A writer can finish while the page monitor is held, and page close can finish while a
     * second transaction meets a close holding the page monitor.
     *
     * @throws Exception on timeout or thread interruption
     */
    @Test(timeout = 10000)
    public void concurrentCommitAndPageCloseDoNotWaitOnEachOther() throws Exception {
        try (Database database = open(); var workers = Executors.newFixedThreadPool(2)) {
            final Store store = database.getStore("cards");
            final LiveRecordSet result = store.query(Query.all());
            final var page = new ViewPage(result, 2);
            page.queue.runAll();
            final Draft first = draft(store, "A", 1);
            synchronized (page.root) {
                workers.submit(first::commit).get(3, TimeUnit.SECONDS);
            }
            page.queue.runAll();
            final Card a = page.card(0);

            final Draft second = draft(store, "B", 2);
            final CountDownLatch validating = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final var writer = workers.submit(() -> database.commit(List.of(second), List.of(),
                () -> {
                    validating.countDown();
                    await(release);
                }));
            final CountDownLatch closing = new CountDownLatch(1);
            try {
                await(validating);
                final var close = workers.submit(() -> {
                    synchronized (page.root) {
                        closing.countDown();
                        page.root.closePage();
                    }
                });
                await(closing);
                release.countDown();
                writer.get(3, TimeUnit.SECONDS);
                close.get(3, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            page.queue.runAll();
            assertTrue(a.isDisposed());
            assertEquals(1, page.created.get());
            assertEquals(2, result.getRecords().size());
        }
    }

    /**
     * No unowned or nonempty container can be bound.
     */
    @Test
    public void rejectsPanelsOutsideItsOwnershipContract() {
        final var records = new ManualResults(List.of());
        final var limit = new IntegerModel(2);
        final var queue = new ManualQueue();
        assertThrows(IllegalArgumentException.class,
            () -> LiveRecordPanel.bind(new Panel(), records, limit, Card::new, queue));
        final Panel nonEmpty = new Panel(new Section());
        new RootWidget(nonEmpty);
        assertThrows(IllegalArgumentException.class,
            () -> LiveRecordPanel.bind(nonEmpty, records, limit, Card::new, queue));
    }

    /**
     * @return in-memory demonstration schema
     */
    private static Database open() {
        return Database.builder().store("cards", Schema.of(NAME, AGE, ACTIVE)).build();
    }

    /**
     * @param store target store
     * @param name display name
     * @param rank ordering key
     * @return prepared draft
     */
    private static Draft draft(final Store store, final String name, final int rank) {
        final Draft draft = store.createDraft();
        draft.model(NAME).setData(name);
        draft.model(AGE).setData(rank);
        draft.model(ACTIVE).setData(true);
        return draft;
    }

    /**
     * @param signal barrier signal
     */
    private static void await(final CountDownLatch signal) {
        try {
            assertTrue(signal.await(3, TimeUnit.SECONDS));
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    /**
     * Keeps page state and its manually drivable execution queue together.
     */
    private static final class ViewPage {
        /**
         * Page target.
         */
        private final Panel panel = new Panel();

        /**
         * Page owner.
         */
        private final RootWidget root = new RootWidget(this.panel);

        /**
         * Local, independently editable limit.
         */
        private final IntegerModel limit;

        /**
         * Manual asynchronous scheduler.
         */
        private final ManualQueue queue = new ManualQueue();

        /**
         * Number of times the page allocated a card.
         */
        private final AtomicInteger created = new AtomicInteger();

        /**
         * Page binding.
         */
        private final LiveRecordPanel binding;

        /**
         * @param records shared query
         * @param maximum initial number to show
         */
        private ViewPage(final LiveRecordSet records, final int maximum) {
            this.limit = new IntegerModel(maximum);
            this.binding = LiveRecordPanel.bind(this.panel, records, this.limit, record -> {
                this.created.incrementAndGet();
                return new Card(record);
            }, this.queue);
        }

        /**
         * @param index visual position
         * @return displayed card
         */
        private Card card(final int index) {
            return (Card) this.panel.getChild(index);
        }

        /**
         * @return visible names in display order
         */
        private List<String> names() {
            final List<String> names = new ArrayList<>();
            for (int index = 0; index < this.panel.getChildCount(); index++) {
                names.add(this.card(index).input.getTextModel().getData());
            }
            return names;
        }
    }

    /**
     * A model-backed card with inspectable lifecycle.
     */
    private static final class Card extends Panel {
        /**
         * Editable field kept across a reorder.
         */
        private final InputField input = new InputField();

        /**
         * @param record display record
         */
        private Card(final DataRecord record) {
            this.input.setTextModel(record.model(NAME));
            this.add(new Section(this.input));
        }

        /**
         * @return whether disposal released model bindings
         */
        private boolean isDisposed() {
            return this.isRetired();
        }
    }

    /**
     * Allows a test to delay a job while still accepting publications from other threads.
     */
    private static final class ManualQueue implements Executor {
        /**
         * Pending jobs.
         */
        private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();

        @Override
        public void execute(final Runnable action) {
            this.tasks.add(action);
        }

        /**
         * Completes queued work.
         */
        private void runAll() {
            Runnable task;
            while ((task = this.tasks.poll()) != null) {
                task.run();
            }
        }
    }

    /**
     * Source that can replay an identical snapshot.
     */
    private static final class ManualResults implements LiveRecordSet {
        /**
         * Initial membership.
         */
        private final List<DataRecord> initial;

        /**
         * Number of detaches.
         */
        private final AtomicInteger detaches = new AtomicInteger();

        /**
         * Current listener.
         */
        private Consumer<? super List<DataRecord>> listener;

        /**
         * @param initial initial membership
         */
        private ManualResults(final List<DataRecord> initial) {
            this.initial = initial;
        }

        @Override
        public List<DataRecord> getRecords() {
            return this.initial;
        }

        @Override
        public Subscription subscribe(final RecordSetListener unused) {
            throw new AssertionError("Binding must use snapshot subscriptions");
        }

        @Override
        public Subscription subscribeSnapshots(final Consumer<? super List<DataRecord>> observer) {
            this.listener = observer;
            this.listener.accept(this.initial);
            return () -> {
                this.listener = null;
                this.detaches.incrementAndGet();
            };
        }

        /**
         * @param records next membership
         */
        private void publish(final List<DataRecord> records) {
            if (this.listener != null) {
                this.listener.accept(records);
            }
        }
    }
}
