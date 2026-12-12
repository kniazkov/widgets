/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.protocol.Update;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.IntStream;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests indexed Panel operations at the widget and browser update boundary.
 */
public final class PanelOrderingTest {
    /**
     * Inserts at the beginning, middle and end, with an unchanged parent for existing blocks.
     */
    @Test
    public void insertsAtAnyBoundary() {
        final Section a = new Section();
        final Section b = new Section();
        final Section c = new Section();
        final Section d = new Section();
        final Panel panel = new Panel(b);
        final WidgetSandbox<Panel> sandbox = WidgetSandbox.open(panel);
        sandbox.clearUpdates();
        panel.insert(0, a);
        panel.insert(2, d);
        panel.insert(2, c);
        assertEquals(List.of(a, b, c, d), children(panel));
        assertSame(panel, b.getParent().orElseThrow());
        final List<JsonObject> updates = sandbox.drainUpdates();
        assertInsertion(updates, a, 0);
        assertInsertion(updates, c, 2);
        assertInsertion(updates, d, 2);
    }

    /**
     * Moves in both directions while sending a single attachment update per actual change.
     */
    @Test
    public void movesWithoutDetachingAndSkipsNoop() {
        final Section a = new Section();
        final Section b = new Section();
        final Section c = new Section();
        final Panel panel = new Panel(a, b, c);
        final WidgetSandbox<Panel> sandbox = WidgetSandbox.open(panel);
        sandbox.clearUpdates();
        panel.move(2, 0);
        assertEquals(List.of(c, a, b), children(panel));
        assertMove(sandbox, c, 0);
        panel.move(0, 2);
        assertEquals(List.of(a, b, c), children(panel));
        assertMove(sandbox, c, 3);
        panel.move(0, 1);
        assertEquals(List.of(b, a, c), children(panel));
        assertMove(sandbox, a, 2);
        assertSame(panel, a.getParent().orElseThrow());
        assertSame(panel, c.getParent().orElseThrow());
        panel.move(1, 1);
        assertTrue(sandbox.drainUpdates().isEmpty());
    }

    /**
     * Bad indices, duplicate ownership, cycles and disposed blocks leave the tree unchanged.
     */
    @Test
    public void rejectsInvalidOperationsBeforeUpdating() {
        final Panel inner = new Panel();
        final Panel outer = new Panel(inner);
        final Section detached = new Section();
        final Section retired = new Section();
        outer.add(retired);
        final WidgetSandbox<Panel> sandbox = WidgetSandbox.open(outer);
        retired.dispose();
        sandbox.clearUpdates();
        assertThrows(IndexOutOfBoundsException.class, () -> outer.insert(-1, detached));
        assertThrows(IndexOutOfBoundsException.class, () -> outer.insert(2, detached));
        assertThrows(IndexOutOfBoundsException.class, () -> outer.move(-1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> outer.move(0, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> inner.move(0, 0));
        assertThrows(NullPointerException.class, () -> outer.insert(0, null));
        assertThrows(IllegalArgumentException.class, () -> outer.insert(0, inner));
        assertThrows(IllegalArgumentException.class, () -> inner.insert(0, outer));
        assertThrows(IllegalArgumentException.class, () -> inner.insert(0, inner));
        assertThrows(IllegalArgumentException.class, () -> outer.insert(0, retired));
        assertEquals(List.of(inner), children(outer));
        assertSame(outer, inner.getParent().orElseThrow());
        assertTrue(children(inner).isEmpty());
        assertTrue(detached.getParent().isEmpty());
        assertTrue(sandbox.drainUpdates().isEmpty());
    }

    /**
     * A disposed panel still has its child list, but cannot reorder those retired children.
     */
    @Test
    public void rejectsMovesInADisposedPanel() {
        final Section first = new Section();
        final Section second = new Section();
        final Panel panel = new Panel(first, second);
        panel.dispose();
        assertThrows(IllegalStateException.class, () -> panel.move(0, 1));
        assertEquals(List.of(first, second), children(panel));
    }

    /**
     * The very same insertion path accepts a transfer within a root but rejects an exported
     * block from a different root before either list or browser queue changes.
     */
    @Test
    public void transfersOnlyBetweenCompatibleOwners() {
        final Section migrating = new Section();
        final Panel source = new Panel(migrating);
        final Panel target = new Panel();
        final Panel foreign = new Panel();
        final RootWidget first = new RootWidget(source, target);
        final RootWidget second = new RootWidget(foreign);
        final TreeSet<Update> updates = new TreeSet<>();
        first.collectBrowserUpdates(updates);
        updates.clear();
        second.collectBrowserUpdates(updates);
        assertThrows(IllegalArgumentException.class, () -> foreign.insert(0, migrating));
        assertSame(source, migrating.getParent().orElseThrow());
        assertEquals(List.of(migrating), children(source));
        assertTrue(children(foreign).isEmpty());
        updates.clear();
        first.collectBrowserUpdates(updates);
        second.collectBrowserUpdates(updates);
        assertTrue(updates.isEmpty());

        target.insert(0, migrating);
        assertTrue(children(source).isEmpty());
        assertSame(target, migrating.getParent().orElseThrow());
        assertEquals(List.of(migrating), children(target));
    }

    /**
     * Snapshots the immediate children in their public order.
     *
     * @param panel container to inspect
     * @return ordered children
     */
    private static List<BlockWidget<?>> children(final Panel panel) {
        return IntStream.range(0, panel.getChildCount()).mapToObj(panel::getChild).toList();
    }

    /**
     * Asserts the wire index and absence of detach/create operations for a move.
     *
     * @param sandbox panel under test
     * @param widget moved block
     * @param index reference index in the pre-move DOM
     */
    private static void assertMove(final WidgetSandbox<Panel> sandbox,
            final Widget<?> widget, final int index) {
        final List<JsonObject> updates = sandbox.drainUpdates();
        assertEquals(1, updates.size());
        assertInsertion(updates, widget, index);
    }

    /**
     * Checks the wire index of a single matching insertion update.
     *
     * @param updates browser updates
     * @param widget affected block
     * @param index expected wire index
     */
    private static void assertInsertion(final List<JsonObject> updates,
            final Widget<?> widget, final int index) {
        final List<JsonObject> insertions = WidgetSandbox.findUpdates(updates, "insert child",
            widget);
        assertEquals(1, insertions.size());
        assertEquals(index, insertions.get(0).get("index").intValue());
    }
}
