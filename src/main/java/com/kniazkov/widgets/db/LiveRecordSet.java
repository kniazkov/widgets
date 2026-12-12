/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.db;

import java.util.List;
import java.util.function.Consumer;

/**
 * A query result that keeps its membership and ordering synchronized with a store.
 */
public interface LiveRecordSet {
    /**
     * Returns a snapshot of matching records.
     *
     * @return matching records
     */
    List<DataRecord> getRecords();

    /**
     * Subscribes to structural and value changes.
     *
     * @param listener listener
     * @return subscription used to detach the listener
     */
    Subscription subscribe(RecordSetListener listener);

    /**
     * Observes snapshots in commit order, starting with the current result (even if empty).
     * Registration and the initial notification are atomic with respect to database writes.
     * After that, a successful change affecting this result produces one notification with
     * the final order, even if several records changed or only values changed.
     *
     * <p>Each list is immutable. Its records are live canonical objects, not historical
     * copies of field values. Callbacks run on the database dispatcher; they must not write
     * to the database or wait for another thread. To update widgets, hand the list off to
     * the page's execution context without blocking the dispatcher.
     *
     * @param listener snapshot observer
     * @return independently detachable and idempotent registration
     * @throws UnsupportedOperationException when a custom result does not implement snapshots
     */
    default Subscription subscribeSnapshots(final Consumer<? super List<DataRecord>> listener) {
        throw new UnsupportedOperationException("Atomic snapshots are not supported");
    }
}
