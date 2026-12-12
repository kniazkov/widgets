/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.db;

import com.kniazkov.widgets.model.Binding;
import com.kniazkov.widgets.model.Model;
import com.kniazkov.widgets.view.BlockWidget;
import com.kniazkov.widgets.view.Panel;
import com.kniazkov.widgets.view.RootWidget;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Binds an empty page-owned panel to an ordered live record set.
 *
 * <p>Each continuously visible UUID keeps its original block and model bindings. A block
 * leaving the visible prefix is disposed, not retained off-screen. The factory must return
 * a fresh, detached block and may bind it to the record's live field models.
 */
public final class LiveRecordPanel implements Subscription {
    /**
     * Limit value that exposes the entire result.
     */
    public static final int SHOW_ALL = -1;

    /**
     * Reports errors in asynchronous page work.
     */
    private static final Logger LOGGER = Logger.getLogger(LiveRecordPanel.class.getName());

    /**
     * Owning page.
     */
    private final RootWidget root;

    /**
     * Container reserved for this binding's blocks.
     */
    private final Panel panel;

    /**
     * Creates a new block only when its record becomes visible.
     */
    private final Function<? super DataRecord, ? extends BlockWidget<?>> factory;

    /**
     * Asynchronous queue, never called inline with a database observer.
     */
    private final Executor queue;

    /**
     * Most recent snapshot and limit, independently updated by their respective sources.
     */
    private final AtomicReference<View> latest = new AtomicReference<>(new View(List.of(), 0));

    /**
     * Whether a newer view awaits reconciliation.
     */
    private final AtomicBoolean dirty = new AtomicBoolean();

    /**
     * Ensures there is at most one scheduled or running reconciliation task.
     */
    private final AtomicBoolean scheduled = new AtomicBoolean();

    /**
     * Immediately invalidates queued work when closing.
     */
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * Visible blocks, accessed only within the page context.
     */
    private final Map<UUID, BlockWidget<?>> blocks = new HashMap<>();

    /**
     * Current page order.
     */
    private final List<UUID> order = new ArrayList<>();

    /**
     * Limits observed by this page.
     */
    private Binding<Integer> limits;

    /**
     * Snapshot registration for this page only.
     */
    private Subscription snapshots;

    /**
     * @param root owning page
     * @param panel target exclusively managed by this binding
     * @param factory detached block factory, called on the owning page
     * @param queue asynchronous work scheduler
     */
    private LiveRecordPanel(final RootWidget root, final Panel panel,
            final Function<? super DataRecord, ? extends BlockWidget<?>> factory,
            final Executor queue) {
        this.root = root;
        this.panel = panel;
        this.factory = factory;
        this.queue = queue;
    }

    /**
     * Binds a panel already attached to a page. Reserve the panel's child list for the binding.
     * Each page must supply its own limit model and block factory output.
     *
     * @param panel attached empty panel
     * @param records shared ordered query
     * @param limit page-owned or thread-safe model: nonnegative cap, or {@link #SHOW_ALL}
     * @param factory fresh detached block factory, invoked in the page context
     * @return binding closed automatically with the page (or explicitly by the application)
     */
    public static LiveRecordPanel bind(final Panel panel, final LiveRecordSet records,
            final Model<Integer> limit,
            final Function<? super DataRecord, ? extends BlockWidget<?>> factory) {
        return bind(panel, records, limit, factory, task -> Thread.startVirtualThread(task));
    }

    /**
     * Starts the binding with a controllable asynchronous queue for tests.
     *
     * @param panel attached empty panel
     * @param records shared query
     * @param limit limit model
     * @param factory block creator
     * @param queue asynchronous scheduler
     * @return initialized binding
     */
    static LiveRecordPanel bind(final Panel panel, final LiveRecordSet records,
            final Model<Integer> limit,
            final Function<? super DataRecord, ? extends BlockWidget<?>> factory,
            final Executor queue) {
        final RootWidget root = Objects.requireNonNull(panel, "panel").getRootWidget()
            .orElseThrow(() -> new IllegalArgumentException("Panel must be attached to a page"));
        final var binding = new LiveRecordPanel(root, panel, Objects.requireNonNull(factory,
            "factory"), Objects.requireNonNull(queue, "queue"));
        if (!root.execute(() -> binding.start(Objects.requireNonNull(records, "records"),
                Objects.requireNonNull(limit, "limit")))) {
            throw new IllegalStateException("Panel's page is closing");
        }
        return binding;
    }

    /**
     * Registers both sources before releasing the page context.
     *
     * @param records shared query
     * @param limit page limit
     */
    private void start(final LiveRecordSet records, final Model<Integer> limit) {
        if (this.panel.getRootWidget().orElse(null) != this.root
                || this.panel.getChildCount() != 0) {
            throw new IllegalArgumentException("Panel must be empty and attached to this page");
        }
        try {
            this.limits = new Binding<>(limit, value -> {
                this.latest.updateAndGet(view -> new View(view.records(), value));
                this.request();
            });
            this.snapshots = records.subscribeSnapshots(snapshot -> {
                /*
                 * The database dispatcher only publishes the list and queues work. The page
                 * may already be waiting on that dispatcher (for example during a commit).
                 */
                this.latest.updateAndGet(view -> new View(snapshot, view.limit()));
                this.request();
            });
            this.root.onClose(this::close);
        } catch (final RuntimeException | Error failure) {
            this.close();
            throw failure;
        }
    }

    /**
     * Records that the inputs changed and ensures one worker is queued.
     */
    private void request() {
        if (!this.closed.get()) {
            this.dirty.set(true);
            this.schedule();
        }
    }

    /**
     * Starts a worker without waiting for the page's monitor.
     */
    private void schedule() {
        if (!this.closed.get() && this.scheduled.compareAndSet(false, true)) {
            this.queue.execute(this::drain);
        }
    }

    /**
     * Applies the latest view serially; scheduled work never carries a stale snapshot.
     */
    private void drain() {
        try {
            while (!this.closed.get() && this.dirty.getAndSet(false)) {
                this.root.execute(() -> {
                    if (!this.closed.get()
                            && this.panel.getRootWidget().orElse(null) == this.root) {
                        this.reconcile(this.latest.get());
                    }
                });
            }
        } catch (final RuntimeException failure) {
            LOGGER.log(Level.WARNING, "Live record panel reconciliation failed", failure);
            this.close();
        } finally {
            this.scheduled.set(false);
            /*
             * A publisher can set dirty while the old worker still owns the scheduled flag.
             */
            if (this.dirty.get()) {
                this.schedule();
            }
        }
    }

    /**
     * Removes hidden blocks before inserting or moving the visible prefix.
     *
     * @param view current snapshot and limit
     */
    private void reconcile(final View view) {
        final int end = view.limit() == SHOW_ALL ? view.records().size()
            : Math.min(Math.max(0, view.limit()), view.records().size());
        final List<DataRecord> visible = view.records().subList(0, end);
        final Set<UUID> keep = new HashSet<>();
        for (final DataRecord record : visible) {
            if (!keep.add(record.getId())) {
                throw new IllegalArgumentException("Duplicate record in the visible snapshot");
            }
        }
        this.order.removeIf(id -> {
            if (keep.contains(id)) {
                return false;
            }
            this.blocks.remove(id).dispose();
            return true;
        });
        for (int to = 0; to < visible.size(); to++) {
            final DataRecord record = visible.get(to);
            final UUID id = record.getId();
            if (!this.blocks.containsKey(id)) {
                final BlockWidget<?> block = Objects.requireNonNull(this.factory.apply(record),
                    "factory returned null");
                if (block.getParent().isPresent()) {
                    throw new IllegalArgumentException("Record block must be detached");
                }
                this.panel.insert(to, block);
                this.blocks.put(id, block);
                this.order.add(to, id);
            } else if (!id.equals(this.order.get(to))) {
                final int from = this.order.indexOf(id);
                this.panel.move(from, to);
                this.order.add(to, this.order.remove(from));
            }
        }
    }

    /**
     * Stops accepting updates immediately and queues detachment and disposal outside the caller.
     */
    @Override
    public void close() {
        if (this.closed.compareAndSet(false, true)) {
            this.queue.execute(this::release);
        }
    }

    /**
     * Detaches outside the page's monitor: subscription close may wait for the database thread.
     */
    private void release() {
        try {
            if (this.snapshots != null) {
                this.snapshots.close();
            }
        } finally {
            this.releasePage();
        }
    }

    /**
     * Releases the limit listener and page state in the same context as page model edits.
     */
    private void releasePage() {
        synchronized (this.root) {
            try {
                if (this.limits != null) {
                    this.limits.close();
                }
            } finally {
                /*
                 * Even if the page is already closing, its limit model may be non-thread-safe.
                 */
                this.latest.set(new View(List.of(), 0));
                this.root.execute(() -> this.blocks.values().forEach(BlockWidget::dispose));
                this.blocks.clear();
                this.order.clear();
            }
        }
    }

    /**
     * @param records immutable list with live record values
     * @param limit current page limit
     */
    private record View(List<DataRecord> records, int limit) {
    }
}
