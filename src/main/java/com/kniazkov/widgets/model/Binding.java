/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.model;

import com.kniazkov.widgets.common.Listener;
import java.util.ArrayDeque;
import java.util.Objects;

/**
 * Owns a subscription to a replaceable model. Model methods and the view listener
 * are never called with the binding monitor held: either may call a dispatcher
 * whose callbacks re-enter this binding.
 *
 * <p>Concurrent replacements invalidate older registrations immediately. A registration
 * still being installed is removed by its installing thread. View callbacks are
 * serialized without making another thread wait for the active callback; reentrant
 * and concurrent updates are queued. An already selected callback may finish after
 * replacement or close, but obsolete queued callbacks are discarded.</p>
 *
 * @param <T> model data type
 */
public final class Binding<T> implements AutoCloseable {
    /**
     * Current registration; all mutable state below is guarded by this binding.
     */
    private Registration current;
    /**
     * Permanently closed flag.
     */
    private boolean closed;
    /**
     * Whether a thread is already delivering callbacks.
     */
    private boolean draining;
    /**
     * Pending callbacks, including reentrant updates.
     */
    private final ArrayDeque<Delivery> pending = new ArrayDeque<>();
    /**
     * Borrowed view listener.
     */
    private final Listener<T> listener;

    /**
     * Subscribes and delivers the initial value, unless a subscription callback
     * already supplied a newer value.
     * @param model source model
     * @param listener view listener
     */
    public Binding(final Model<T> model, final Listener<T> listener) {
        this.listener = Objects.requireNonNull(listener);
        this.replace(Objects.requireNonNull(model), null);
    }

    /**
     * @param base shared style source
     * @param listener view listener
     * @param <D> property type
     * @return binding owning only its private style cascade
     */
    public static <D> Binding<D> ofStyle(final Model<D> base, final Listener<D> listener) {
        final Binding<D> binding = new Binding<>(listener);
        binding.setStyleModel(base);
        return binding;
    }

    /**
     * @param listener view listener for an initially empty style binding
     */
    private Binding(final Listener<T> listener) {
        this.listener = Objects.requireNonNull(listener);
    }

    /**
     * @param base borrowed style source, never closed by this binding
     */
    public void setStyleModel(final Model<T> base) {
        synchronized (this) {
            this.requireOpen();
        }
        final CascadingModel<T> owned = new CascadingModel<>(Objects.requireNonNull(base));
        this.replace(owned, owned);
    }

    /**
     * @return currently selected model, also available after close
     */
    public synchronized Model<T> getModel() {
        return this.current.model;
    }

    /**
     * @param model borrowed replacement model
     */
    public void setModel(final Model<T> model) {
        this.replace(Objects.requireNonNull(model), null);
    }

    /**
     * Rejects reopening a closed binding. Must be called under the monitor.
     */
    private void requireOpen() {
        if (this.closed) {
            throw new IllegalStateException("Binding is closed");
        }
    }

    /**
     * Selects a new generation before making any potentially blocking model calls.
     * @param model replacement source
     * @param owned optional privately owned cascade
     */
    private void replace(final Model<T> model, final CascadingModel<T> owned) {
        final Registration next = new Registration(model, owned);
        final Registration previous;
        final boolean rejected;
        synchronized (this) {
            rejected = this.closed;
            if (!rejected && this.current != null && !this.current.retired
                    && this.current.model == model) {
                return;
            }
            if (rejected) {
                previous = null;
            } else {
                previous = this.current;
                this.current = next;
                this.pending.clear();
                if (previous != null) {
                    previous.retired = true;
                }
            }
        }
        if (rejected) {
            if (owned != null) {
                owned.close();
            }
            throw new IllegalStateException("Binding is closed");
        }
        try {
            this.install(next);
        } finally {
            this.release(previous);
        }
    }

    /**
     * Registers outside the monitor, then reads a snapshot only if no callback
     * has already delivered data. A callback during that read supersedes the snapshot.
     * @param entry registration to install
     */
    private void install(final Registration entry) {
        try {
            entry.model.addListener(entry);
            final boolean read;
            synchronized (this) {
                read = !entry.retired && entry.revision == 0;
            }
            if (read) {
                final T data = entry.model.getData();
                this.offer(entry, data, true);
            }
        } catch (final RuntimeException | Error failure) {
            synchronized (this) {
                entry.retired = true;
                if (this.current == entry) {
                    this.pending.clear();
                }
            }
            throw failure;
        } finally {
            synchronized (this) {
                entry.installed = true;
            }
            this.release(entry);
        }
    }

    /**
     * Claims cleanup once installation has finished. In particular, close does
     * not wait for an in-progress addListener call on another dispatcher.
     * @param entry possibly retired registration
     */
    private void release(final Registration entry) {
        synchronized (this) {
            if (entry == null || !entry.retired || !entry.installed || entry.released) {
                return;
            }
            entry.released = true;
        }
        try {
            entry.model.removeListener(entry);
        } finally {
            if (entry.owned != null) {
                entry.owned.close();
            }
        }
    }

    /**
     * @param entry source generation
     * @param data value to deliver
     * @param initial whether this is the initial snapshot
     */
    private void offer(final Registration entry, final T data, final boolean initial) {
        synchronized (this) {
            if (this.closed || this.current != entry || entry.retired
                    || (initial && entry.revision != 0)) {
                return;
            }
            entry.revision++;
            this.pending.addLast(new Delivery(entry, data));
            if (this.draining) {
                return;
            }
            this.draining = true;
        }
        this.drain();
    }

    /**
     * Delivers outside all internal monitors, including when a callback throws.
     */
    private void drain() {
        Throwable failure = null;
        while (true) {
            final Delivery delivery;
            synchronized (this) {
                delivery = this.pending.pollFirst();
                if (delivery == null) {
                    this.draining = false;
                    break;
                }
                if (this.closed || this.current != delivery.entry || delivery.entry.retired) {
                    continue;
                }
            }
            try {
                this.listener.accept(delivery.data);
            } catch (final RuntimeException | Error error) {
                if (failure == null) {
                    failure = error;
                } else if (failure != error) {
                    failure.addSuppressed(error);
                }
            }
        }
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

    /**
     * Detaches subscriptions, never closing a caller-owned model.
     */
    @Override
    public void close() {
        final Registration entry;
        synchronized (this) {
            if (this.closed) {
                return;
            }
            this.closed = true;
            this.pending.clear();
            entry = this.current;
            if (entry != null) {
                entry.retired = true;
            }
        }
        this.release(entry);
    }

    /**
     * A strongly retained listener unique to one registration generation.
     */
    private final class Registration implements Listener<T> {
        /**
         * Borrowed source model.
         */
        private final Model<T> model;
        /**
         * Optional private cascade to release with this registration.
         */
        private final CascadingModel<T> owned;
        /**
         * Whether the installing thread has finished its external calls.
         */
        private boolean installed;
        /**
         * Whether replacement, close or failure invalidated this generation.
         */
        private boolean retired;
        /**
         * Whether a thread has claimed cleanup.
         */
        private boolean released;
        /**
         * Count of accepted notifications; protects the initial snapshot.
         */
        private long revision;

        /**
         * @param model source model
         * @param owned optional private cascade
         */
        private Registration(final Model<T> model, final CascadingModel<T> owned) {
            this.model = model;
            this.owned = owned;
        }

        @Override
        public void accept(final T data) {
            Binding.this.offer(this, data, false);
        }
    }

    /**
     * One queued view update.
     */
    private final class Delivery {
        /**
         * Generation which emitted the value.
         */
        private final Registration entry;
        /**
         * Value to deliver.
         */
        private final T data;

        /**
         * @param entry source generation
         * @param data value to deliver
         */
        private Delivery(final Registration entry, final T data) {
            this.entry = entry;
            this.data = data;
        }
    }
}
