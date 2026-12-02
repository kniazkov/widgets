/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.protocol.Beep;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests one-shot sound commands and their public API.
 */
public final class BeepTest {
    /**
     * Repeated calls remain distinct; parameters survive serialization and cloning.
     */
    @Test
    public void emitsDefaultsAndCustomTone() {
        final RootWidget root = new RootWidget();
        final var sandbox = WidgetSandbox.open(root);
        sandbox.clearUpdates();
        root.beep();
        root.beep();
        root.beep(1200, 250, 0.3);
        final var updates = WidgetSandbox.findUpdates(sandbox.drainUpdates(), "beep");
        assertEquals(3, updates.size());
        assertEquals("880", updates.get(0).get("frequency").toString());
        assertEquals("120", updates.get(0).get("duration").toString());
        assertEquals("0.15", updates.get(0).get("volume").toString());
        assertNotEquals(updates.get(0).get("id"), updates.get(1).get("id"));
        assertEquals("1200", updates.get(2).get("frequency").toString());
        assertEquals("250", updates.get(2).get("duration").toString());
        assertEquals("0.3", updates.get(2).get("volume").toString());
        final Beep original = new Beep(20, 10, 0);
        final var copy = original.clone();
        assertNotEquals(original.getId(), copy.getId());
        assertNull(original.coalescingKey());
        final JsonObject data = new JsonObject();
        copy.serialize(data);
        assertEquals("beep", data.get("action").stringValue());
        assertEquals("20", data.get("frequency").toString());
        assertEquals("10", data.get("duration").toString());
        new Beep(20000, 5000, 1);
    }

    /**

     * Invalid commands must not enter the outgoing stream.

     */
    @Test
    public void rejectsInvalidArgumentsWithoutEnqueuing() {
        final RootWidget root = new RootWidget();
        final var sandbox = WidgetSandbox.open(root);
        sandbox.clearUpdates();
        for (final int frequency : new int[]{19, 20001, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> root.beep(frequency, 120, 0.15));
        }
        for (final int duration : new int[]{9, 5001, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> root.beep(880, duration, 0.15));
        }
        for (final double volume : new double[]{-0.1, 1.1, Double.NaN,
                Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> root.beep(880, 120, volume));
        }
        assertTrue(sandbox.drainUpdates().isEmpty());
    }
}
