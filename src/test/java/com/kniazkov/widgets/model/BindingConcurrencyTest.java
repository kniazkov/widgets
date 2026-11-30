/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.model;

import com.kniazkov.widgets.common.Listener;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Forced interleavings for subscription ownership, stale events and reentrancy.
 * Every worker is bounded and daemonized so a regression cannot hang the test JVM.
 */
public final class BindingConcurrencyTest {
    /**
     * Closing while addListener is blocked must not leak the eventual subscription.
     */
    @Test(timeout = 10000)
    public void closeDuringRegistration() throws Exception {
        final Probe initial = new Probe("initial");
        final Probe next = new Probe("next");
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Binding<String> binding = new Binding<>(initial, seen::add);
        final Gate gate = new Gate();
        next.onAdd = gate::block;
        final FutureTask<Void> change = start(() -> binding.setModel(next));
        gate.entered();
        try {
            finish(start(binding::close));
        } finally {
            gate.release();
        }
        finish(change);
        assertEquals(List.of("initial"), seen);
        assertEquals(0, initial.listeners.size());
        assertEquals(0, next.listeners.size());
        assertEquals(1, next.removals.get());
        binding.close();
        assertThrows(IllegalStateException.class, () -> binding.setModel(initial));
    }

    /**
     * A newer replacement wins even if the older addListener completes last.
     */
    @Test(timeout = 10000)
    public void replacementDuringRegistration() throws Exception {
        final Probe initial = new Probe("initial");
        final Probe slow = new Probe("slow");
        final Probe winner = new Probe("winner");
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Binding<String> binding = new Binding<>(initial, seen::add);
        final Gate gate = new Gate();
        slow.onAdd = gate::block;
        final FutureTask<Void> change = start(() -> binding.setModel(slow));
        gate.entered();
        try {
            finish(start(() -> binding.setModel(winner)));
        } finally {
            gate.release();
        }
        finish(change);
        slow.emit("obsolete");
        winner.emit("latest");
        assertSame(winner, binding.getModel());
        assertEquals(List.of("initial", "winner", "latest"), seen);
        assertEquals(0, slow.listeners.size());
        assertEquals(0, initial.listeners.size());
        binding.close();
        assertEquals(0, winner.listeners.size());
    }

    /**
     * A delayed snapshot must not overwrite a value delivered during the read.
     */
    @Test(timeout = 10000)
    public void updateDuringInitialRead() throws Exception {
        final Probe model = new Probe("snapshot");
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Gate gate = new Gate();
        model.onRead = gate::block;
        final AtomicReference<Binding<String>> result = new AtomicReference<>();
        final FutureTask<Void> create = start(() -> result.set(new Binding<>(model, seen::add)));
        gate.entered();
        try {
            model.emit("newer");
        } finally {
            gate.release();
        }
        finish(create);
        assertEquals(List.of("newer"), seen);
        result.get().close();
        assertEquals(0, model.listeners.size());
    }

    /**
     * A model may synchronously emit from addListener, before it returns.
     */
    @Test
    public void subscriptionCallbackSupersedesInitialSnapshot() {
        final Probe model = new Probe("old");
        model.onAdd = () -> model.emit("subscribed");
        final List<String> seen = new CopyOnWriteArrayList<>();
        try (Binding<String> binding = new Binding<>(model, seen::add)) {
            assertEquals(List.of("subscribed"), seen);
            assertSame(model, binding.getModel());
            assertEquals(0, model.reads.get());
        }
    }

    /**
     * Changing models from inside a callback must not recurse or keep stale events.
     */
    @Test
    public void reentrantReplacementAndLateOldCallback() {
        final Probe first = new Probe("first");
        final Probe second = new Probe("second");
        final AtomicReference<Binding<String>> reference = new AtomicReference<>();
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Binding<String> binding = new Binding<>(first, value -> {
            seen.add(value);
            if (value.equals("switch")) {
                reference.get().setModel(second);
                first.emit("stale");
            }
        });
        reference.set(binding);
        final Listener<String> obsolete = first.listeners.getFirst();
        first.emit("switch");
        obsolete.accept("late");
        assertEquals(List.of("first", "switch", "second"), seen);
        binding.close();
        obsolete.accept("after close");
        assertEquals(3, seen.size());
    }

    /**
     * Concurrent replacement must not wait for a running view callback.
     */
    @Test(timeout = 10000)
    public void serializesDeliveryWithoutBlockingReplacement() throws Exception {
        final Probe first = new Probe("first");
        final Probe second = new Probe("second");
        final Gate gate = new Gate();
        final List<String> seen = new CopyOnWriteArrayList<>();
        final AtomicInteger active = new AtomicInteger();
        final AtomicInteger maximum = new AtomicInteger();
        final Binding<String> binding = new Binding<>(first, value -> {
            maximum.accumulateAndGet(active.incrementAndGet(), Math::max);
            try {
                if (value.equals("blocked")) {
                    gate.block();
                }
                seen.add(value);
            } finally {
                active.decrementAndGet();
            }
        });
        final FutureTask<Void> notify = start(() -> first.emit("blocked"));
        gate.entered();
        try {
            first.emit("discard queued old value");
            finish(start(() -> binding.setModel(second)));
            second.emit("final");
        } finally {
            gate.release();
        }
        finish(notify);
        assertEquals(List.of("first", "blocked", "second", "final"), seen);
        assertEquals(1, maximum.get());
        binding.close();
    }

    /**
     * A throwing callback must not strand the delivery queue.
     */
    @Test
    public void recoversAfterListenerFailure() {
        final Probe model = new Probe("initial");
        final List<String> seen = new CopyOnWriteArrayList<>();
        try (Binding<String> binding = new Binding<>(model, value -> {
            if (value.equals("bad")) {
                model.emit("queued");
                throw new IllegalArgumentException("expected");
            }
            seen.add(value);
        })) {
            assertThrows(IllegalArgumentException.class, () -> model.emit("bad"));
            model.emit("after");
            assertEquals(List.of("initial", "queued", "after"), seen);
            assertSame(model, binding.getModel());
        }
    }

    /**
     * Failed installation, including a partial subscription, is always cleaned up.
     */
    @Test
    public void cleansFailedSubscriptionsAndCanRetry() {
        for (final String phase : List.of("add", "read", "listener")) {
            final Probe model = new Probe("bad");
            final Runnable fail = () -> {
                throw new IllegalArgumentException("expected");
            };
            if (phase.equals("add")) {
                model.onAdd = fail;
            } else if (phase.equals("read")) {
                model.onRead = fail;
            }
            assertThrows(IllegalArgumentException.class, () -> new Binding<>(model, value -> {
                if (phase.equals("listener")) {
                    fail.run();
                }
            }));
            assertEquals(phase, 0, model.listeners.size());
        }
        final Probe initial = new Probe("initial");
        final Probe next = new Probe("next");
        final Binding<String> binding = new Binding<>(initial, value -> { });
        next.onRead = () -> {
            throw new IllegalArgumentException("expected");
        };
        assertThrows(IllegalArgumentException.class, () -> binding.setModel(next));
        assertTrue(initial.listeners.isEmpty());
        assertTrue(next.listeners.isEmpty());
        next.onRead = () -> { };
        binding.setModel(next);
        assertEquals(1, next.listeners.size());
        binding.close();
    }

    /**
     * Same-model replacement is a no-op; owned cascades release only their own listeners.
     */
    @Test
    public void ownershipAndIdempotence() {
        final Probe base = new Probe("base");
        final Probe replacement = new Probe("replacement");
        final Binding<String> first = Binding.ofStyle(base, value -> { });
        final Binding<String> second = new Binding<>(base, value -> { });
        assertEquals(2, base.listeners.size());
        second.setModel(base);
        assertEquals(2, base.listeners.size());
        first.setStyleModel(replacement);
        assertEquals(1, base.listeners.size());
        assertEquals(1, replacement.listeners.size());
        first.close();
        first.close();
        assertTrue(replacement.listeners.isEmpty());
        assertFalse(base.listeners.isEmpty());
        assertThrows(IllegalStateException.class, () -> first.setStyleModel(base));
        assertEquals(1, base.listeners.size());
        second.close();
        assertTrue(base.listeners.isEmpty());
    }

    /**
     * Model calls and callbacks must never run under the binding monitor.
     */
    @Test
    public void noExternalCodeUnderBindingMonitor() {
        final Probe first = new Probe("first");
        final Probe next = new Probe("next");
        final AtomicReference<Binding<String>> reference = new AtomicReference<>();
        final Runnable check = () -> {
            assertFalse(Thread.holdsLock(reference.get()));
        };
        final Binding<String> binding = new Binding<>(first, value -> {
            if (reference.get() != null) {
                check.run();
            }
        });
        reference.set(binding);
        first.onRemove = check;
        next.onAdd = check;
        next.onRead = check;
        next.onRemove = check;
        binding.setModel(next);
        next.emit("update");
        binding.close();
    }

    /**
     * Closing during a slow snapshot discards its result and releases the listener.
     */
    @Test(timeout = 10000)
    public void closeDuringSnapshot() throws Exception {
        final Probe first = new Probe("first");
        final Probe next = new Probe("next");
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Binding<String> binding = new Binding<>(first, seen::add);
        final Gate gate = new Gate();
        next.onRead = gate::block;
        final FutureTask<Void> change = start(() -> binding.setModel(next));
        gate.entered();
        try {
            finish(start(binding::close));
            next.emit("obsolete");
        } finally {
            gate.release();
        }
        finish(change);
        assertEquals(List.of("first"), seen);
        assertTrue(first.listeners.isEmpty());
        assertTrue(next.listeners.isEmpty());
    }

    /**
     * A slow unsubscribe must allow its dispatcher to re-enter the binding.
     */
    @Test(timeout = 10000)
    public void reentersDuringUnsubscribe() throws Exception {
        final Probe first = new Probe("first");
        final Probe next = new Probe("next");
        final Probe winner = new Probe("winner");
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Binding<String> binding = new Binding<>(first, seen::add);
        final Gate gate = new Gate();
        first.onRemove = gate::block;
        final FutureTask<Void> change = start(() -> binding.setModel(next));
        gate.entered();
        try {
            finish(start(() -> binding.setModel(winner)));
            first.emit("late");
        } finally {
            gate.release();
        }
        finish(change);
        assertEquals(List.of("first", "next", "winner"), seen);
        assertTrue(first.listeners.isEmpty());
        assertTrue(next.listeners.isEmpty());
        binding.close();
        assertTrue(winner.listeners.isEmpty());
    }

    /**
     * Reentrant notifications are drained iteratively rather than recursively.
     */
    @Test
    public void longReentrantSequenceDoesNotOverflowStack() {
        final Probe model = new Probe("0");
        final AtomicInteger count = new AtomicInteger();
        try (Binding<String> binding = new Binding<>(model, value -> {
            count.incrementAndGet();
            final int number = Integer.parseInt(value);
            if (number < 10000) {
                model.emit(Integer.toString(number + 1));
            }
        })) {
            assertEquals(10001, count.get());
            assertEquals("10000", binding.getModel().getData());
        }
    }

    /**
     * Competing replacements must release every losing registration exactly once.
     */
    @Test(timeout = 15000)
    public void concurrentReplacementStress() throws Exception {
        final List<Probe> models = new CopyOnWriteArrayList<>();
        final Probe initial = new Probe("initial");
        models.add(initial);
        final Binding<String> binding = new Binding<>(initial, value -> { });
        final List<FutureTask<Void>> tasks = new CopyOnWriteArrayList<>();
        for (int worker = 0; worker < 4; worker++) {
            tasks.add(start(() -> {
                for (int iteration = 0; iteration < 500; iteration++) {
                    final Probe model = new Probe("value");
                    models.add(model);
                    binding.setModel(model);
                    model.emit("changed");
                }
            }));
        }
        for (final FutureTask<Void> task : tasks) {
            finish(task);
        }
        binding.close();
        for (final Probe model : models) {
            assertTrue("Leaked subscription", model.listeners.isEmpty());
            assertEquals(1, model.removals.get());
        }
    }

    /**
     * @param action bounded background action
     * @return its completion
     */
    private static FutureTask<Void> start(final Runnable action) {
        final FutureTask<Void> task = new FutureTask<>(action, null);
        Thread.ofPlatform().daemon().start(task);
        return task;
    }

    /**
     * @param task background completion @throws Exception on failure or deadlock
     */
    private static void finish(final FutureTask<Void> task) throws Exception {
        task.get(3, TimeUnit.SECONDS);
    }

    /**
     * Two-phase gate that always times out instead of hanging CI.
     */
    private static final class Gate {
        /**
         * Signals entry into the blocked operation.
         */
        private final CountDownLatch arrival = new CountDownLatch(1);
        /**
         * Releases the blocked operation.
         */
        private final CountDownLatch proceed = new CountDownLatch(1);

        /**
         * Signals arrival and waits for permission to continue.
         */
        private void block() {
            this.arrival.countDown();
            await(this.proceed);
        }

        /**
         * Waits until the operation has entered the gate.
         */
        private void entered() {
            await(this.arrival);
        }

        /**
         * Allows the operation to finish.
         */
        private void release() {
            this.proceed.countDown();
        }

        /**
         * @param latch bounded synchronization gate
         */
        private static void await(final CountDownLatch latch) {
            try {
                assertTrue("Gate timed out", latch.await(4, TimeUnit.SECONDS));
            } catch (final InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError(error);
            }
        }
    }

    /**
     * Thread-safe model with adversarial hooks around subscription and snapshot calls.
     */
    private static final class Probe implements Model<String> {
        /**
         * Current source value.
         */
        private volatile String value;
        /**
         * Strong listener registry for leak assertions.
         */
        private final List<Listener<String>> listeners = new CopyOnWriteArrayList<>();
        /**
         * Number of cleanup attempts.
         */
        private final AtomicInteger removals = new AtomicInteger();
        /**
         * Number of snapshot reads.
         */
        private final AtomicInteger reads = new AtomicInteger();
        /**
         * Hook after the listener is registered.
         */
        private Runnable onAdd = () -> { };
        /**
         * Hook after the initial snapshot is captured.
         */
        private Runnable onRead = () -> { };
        /**
         * Hook before removal.
         */
        private Runnable onRemove = () -> { };

        /**
         * @param value initial value
         */
        private Probe(final String value) {
            this.value = value;
        }

        @Override
        public boolean isValid() {
            return true;
        }

        @Override
        public String getData() {
            this.reads.incrementAndGet();
            final String snapshot = this.value;
            this.onRead.run();
            return snapshot;
        }

        @Override
        public boolean setData(final String value) {
            this.emit(value);
            return true;
        }

        @Override
        public void addListener(final Listener<String> listener) {
            this.listeners.add(listener);
            this.onAdd.run();
        }

        @Override
        public void removeListener(final Listener<String> listener) {
            this.onRemove.run();
            this.listeners.remove(listener);
            this.removals.incrementAndGet();
        }

        @Override
        public void notifyListeners() {
            this.emit(this.value);
        }

        @Override
        public Model<String> deriveWithData(final String value) {
            return new Probe(value);
        }

        /**
         * @param value value to publish synchronously
         */
        private void emit(final String value) {
            this.value = value;
            this.listeners.forEach(listener -> listener.accept(value));
        }
    }
}
