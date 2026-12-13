/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.protocol.ScrollPageToWidget;
import com.kniazkov.widgets.protocol.Update;
import java.util.TreeSet;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Verifies the public page command and its wire representation.
 */
public final class PageScrollTest {
    /**
     * Tests ownership, lifecycle, serialization and one-time queueing.
     */
    @Test
    public void scrollRequiresCurrentAttachmentAndSendsOneCommand() {
        final RootWidget root = new RootWidget();
        final RootWidget other = new RootWidget();
        final Section target = new Section();
        assertThrows(IllegalArgumentException.class, () -> root.scrollIntoView(target));
        other.add(target);
        assertThrows(IllegalArgumentException.class, () -> root.scrollIntoView(target, true));
        other.remove(target);
        root.add(target);
        root.scrollIntoView(target, true);
        final var updates = new TreeSet<Update>();
        root.collectBrowserUpdates(updates);
        final var command = updates.stream().filter(ScrollPageToWidget.class::isInstance)
            .findFirst().orElseThrow();
        final var payload = new JsonObject();
        command.serialize(payload);
        assertEquals(target.getId(), command.getWidgetId());
        assertEquals("scroll page to widget", payload.get("action").stringValue());
        assertTrue(payload.get("highlight").booleanValue());
        assertNotEquals(command.getId(), command.clone().getId());
        assertEquals(command.getWidgetId(), command.clone().getWidgetId());
        updates.clear();
        root.collectBrowserUpdates(updates);
        assertTrue(updates.isEmpty());
        root.remove(target);
        assertThrows(IllegalArgumentException.class, () -> root.scrollIntoView(target));
    }
}
