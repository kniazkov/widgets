/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.db;

import com.kniazkov.widgets.db.persistence.NoPersistence;
import com.kniazkov.widgets.db.persistence.Persistence;
import com.kniazkov.widgets.db.persistence.jdbc.JdbcPersistence;
import com.kniazkov.widgets.db.persistence.jdbc.SqliteDialect;
import com.kniazkov.widgets.db.query.Query;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static com.kniazkov.widgets.db.DatabaseTestSupport.ACTIVE;
import static com.kniazkov.widgets.db.DatabaseTestSupport.AGE;
import static com.kniazkov.widgets.db.DatabaseTestSupport.NAME;
import static com.kniazkov.widgets.db.DatabaseTestSupport.names;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Transaction and lifetime contracts of ordered live record snapshots.
 */
@SuppressWarnings("try")
public final class LiveRecordSnapshotTest {
    /**
     * Isolates SQLite from application data.
     */
    @Rule
    public final TemporaryFolder directory = new TemporaryFolder();

    /**
     * Exercises the same behavior on the in-memory and SQLite-backed databases.
     *
     * @throws Exception on temporary file creation failure
     */
    @Test
    public void publishesOneFinalViewPerAffectedCommit() throws Exception {
        final String url = "jdbc:sqlite:" + this.directory.newFile("snapshot.db");
        for (final Persistence persistence : List.of(
            new NoPersistence(), new JdbcPersistence(url, new SqliteDialect()))) {
            try (Database database = open(persistence)) {
                assertCommitSequence(database);
            }
        }
    }

    /**
     * @param database database to exercise
     */
    private static void assertCommitSequence(final Database database) {
        final Store people = database.getStore("people");
        final LiveRecordSet results = results(people);
        final List<List<DataRecord>> snapshots = new ArrayList<>();
        final List<RecordChange> changes = new ArrayList<>();
        try (Subscription snapshotsSubscription = results.subscribeSnapshots(snapshots::add);
            Subscription changesSubscription = results.subscribe(changes::add)) {
            assertEquals(List.of(List.of()), snapshots);
            final Draft a = draft(people, "A", 10, true);
            final Draft b = draft(people, "B", 20, true);
            final List<DataRecord> inserted = database.commit(List.of(a, b), List.of());
            assertEquals(2, snapshots.size());
            assertEquals(inserted, snapshots.getLast());
            assertSame(inserted.getFirst(), snapshots.getLast().getFirst());
            final DataRecord first = inserted.getFirst();
            final DataRecord second = inserted.getLast();
            final List<DataRecord> original = snapshots.getLast();
            assertThrows(UnsupportedOperationException.class, original::clear);

            final Draft moveA = first.edit();
            final Draft moveB = second.edit();
            moveA.model(AGE).setData(30);
            moveB.model(AGE).setData(5);
            changes.clear();
            database.commit(List.of(moveA, moveB), List.of());
            assertEquals(3, snapshots.size());
            assertEquals(List.of("B", "A"), names(snapshots.getLast()));
            assertEquals(List.of("A", "B"), names(original));
            assertEquals(List.of(
                new RecordChange(RecordChange.Kind.MOVED, first, 0, 1),
                new RecordChange(RecordChange.Kind.MOVED, second, 1, 0)
            ), changes);

            first.model(NAME).setData("A updated");
            assertEquals(4, snapshots.size());
            assertEquals(List.of("B", "A updated"), names(snapshots.getLast()));
            assertEquals("A updated", original.getFirst().model(NAME).getData());

            final DataRecord excluded = draft(people, "Excluded", 8, false).commit();
            final Draft hiddenEdit = excluded.edit();
            hiddenEdit.model(AGE).setData(45);
            database.commit(List.of(hiddenEdit,
                draft(database.getStore("other"), "Elsewhere", 10, true)), List.of());
            assertThrows(IllegalStateException.class, () -> database.commit(
                List.of(draft(people, "Rolled back", 1, true)), List.of(second), () -> {
                    throw new IllegalStateException("Rollback");
                }));
            assertEquals(4, snapshots.size());
            assertEquals(List.of(second, first), results.getRecords());

            second.model(ACTIVE).setData(false);
            assertEquals(5, snapshots.size());
            assertEquals(List.of(first), snapshots.getLast());
        }
    }

    /**
     * A writer started during the initial callback delivers its update after that callback.
     *
     * @throws Exception on thread interruption or timeout
     */
    @Test(timeout = 10000)
    public void initialSnapshotCannotBeOvertakenByACommit() throws Exception {
        try (Database database = open(new NoPersistence());
            var workers = Executors.newFixedThreadPool(2)) {
            final Store people = database.getStore("people");
            draft(people, "Before", 20, true).commit();
            final LiveRecordSet result = results(people);
            final Draft during = draft(people, "During", 10, true);
            final List<List<String>> seen = new ArrayList<>();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch writerStarted = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final var registration = workers.submit(() -> result.subscribeSnapshots(snapshot -> {
                if (seen.isEmpty()) {
                    entered.countDown();
                    await(release);
                }
                seen.add(names(snapshot));
            }));
            try {
                await(entered);
                final var write = workers.submit(() -> {
                    writerStarted.countDown();
                    return during.commit();
                });
                await(writerStarted);
                release.countDown();
                try (Subscription ignored = registration.get(3, TimeUnit.SECONDS)) {
                    write.get(3, TimeUnit.SECONDS);
                    assertEquals(List.of(List.of("Before"), List.of("During", "Before")), seen);
                }
            } finally {
                release.countDown();
            }
        }
    }

    /**
     * Closing a snapshot registration suppresses even already queued batch notifications.
     */
    @Test
    public void detachesQueuedNotificationsAndRejectsReentrantWrites() {
        try (Database database = open(new NoPersistence())) {
            final Store people = database.getStore("people");
            final LiveRecordSet result = results(people);
            final List<List<DataRecord>> seen = new ArrayList<>();
            final Draft reentrant = draft(people, "Reentrant", 10, true);
            final AtomicReference<Subscription> link = new AtomicReference<>();
            link.set(result.subscribeSnapshots(snapshot -> {
                seen.add(snapshot);
                assertThrows(IllegalStateException.class, reentrant::commit);
            }));
            try (Subscription legacy = result.subscribe(change -> link.get().close())) {
                database.commit(List.of(draft(people, "A", 1, true)), List.of());
            }
            link.get().close();
            draft(people, "B", 2, true).commit();
            assertEquals(List.of(List.of()), seen);

            assertThrows(NullPointerException.class, () -> result.subscribeSnapshots(null));
            assertThrows(IllegalArgumentException.class, () -> result.subscribeSnapshots(view -> {
                throw new IllegalArgumentException("Initial listener failed");
            }));
            assertEquals(2, result.getRecords().size());
        }
    }

    /**
     * @param persistence test backend
     * @return initialized database
     */
    private static Database open(final Persistence persistence) {
        final Schema schema = Schema.of(NAME, AGE, ACTIVE);
        return Database.builder().persistence(persistence)
            .store("people", schema).store("other", schema).build();
    }

    /**
     * @param store target store
     * @return active people, ordered by ascending age
     */
    private static LiveRecordSet results(final Store store) {
        return store.query(Query.where(ACTIVE.is(true)).orderBy(AGE.ascending()));
    }

    /**
     * @param store target store
     * @param name display name
     * @param age sort key
     * @param active whether the draft matches the query
     * @return prepared draft
     */
    private static Draft draft(final Store store, final String name, final int age,
            final boolean active) {
        final Draft draft = store.createDraft();
        draft.model(NAME).setData(name);
        draft.model(AGE).setData(age);
        draft.model(ACTIVE).setData(active);
        return draft;
    }

    /**
     * @param signal barrier signal
     */
    private static void await(final CountDownLatch signal) {
        try {
            assertTrue("Timed out waiting for the concurrent operation",
                signal.await(3, TimeUnit.SECONDS));
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
