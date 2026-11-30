/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.model;

import com.kniazkov.widgets.common.Listener;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * Single-threaded reentrancy is legal even for models which are not thread-safe.
 */
public final class ListenerMutationTest {
    /**
     * Every listener detaches itself, guaranteeing mutation before iteration ends.
     */
    @Test
    public void allListenersMayDetachDuringNotification() {
        final StringModel model = new StringModel("before");
        final List<Listener<String>> retained = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        for (int index = 0; index < 10; index++) {
            final Listener<String> listener = new Listener<>() {
                @Override
                public void accept(final String value) {
                    calls.incrementAndGet();
                    model.removeListener(this);
                }
            };
            retained.add(listener);
            model.addListener(listener);
        }
        model.setData("after");
        assertEquals(10, calls.get());
        model.setData("again");
        assertEquals(10, calls.get());
        Reference.reachabilityFence(retained);
    }

    /**
     * Real bindings may rebind from the model callback, alongside other bindings.
     */
    @Test
    public void standardModelSupportsReentrantReplacement() {
        final StringModel first = new StringModel("first");
        final StringModel next = new StringModel("next");
        final List<Binding<String>> bindings = new ArrayList<>();
        final AtomicInteger replacements = new AtomicInteger();
        for (int index = 0; index < 10; index++) {
            final AtomicReference<Binding<String>> reference = new AtomicReference<>();
            final Binding<String> binding = new Binding<>(first, value -> {
                if (value.equals("switch")) {
                    reference.get().setModel(next);
                } else if (value.equals("next")) {
                    replacements.incrementAndGet();
                }
            });
            reference.set(binding);
            bindings.add(binding);
        }
        first.setData("switch");
        assertEquals(10, replacements.get());
        first.setData("obsolete");
        for (final Binding<String> binding : bindings) {
            assertSame(next, binding.getModel());
            binding.close();
        }
    }

    /**
     * New listeners do not accidentally receive the notification already being delivered.
     */
    @Test
    public void additionsStartWithNextNotification() {
        final StringModel model = new StringModel("before");
        final AtomicInteger calls = new AtomicInteger();
        final Listener<String> added = value -> calls.incrementAndGet();
        final Listener<String> original = value -> model.addListener(added);
        model.addListener(original);
        model.setData("first");
        assertEquals(0, calls.get());
        model.setData("second");
        assertEquals(1, calls.get());
        Reference.reachabilityFence(original);
        Reference.reachabilityFence(added);
    }
}
