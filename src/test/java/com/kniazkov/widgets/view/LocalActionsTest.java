/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.widgets.client.EditSelection;
import com.kniazkov.widgets.client.Focus;
import com.kniazkov.widgets.client.ScrollIntoView;
import com.kniazkov.widgets.client.SelectText;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * Local actions contain declarative identities and bounded configuration only.
 */
public final class LocalActionsTest {
    /**
     * Encodes a live target identity, not a JavaScript expression or object tree.
     */
    @Test
    public void serializesLocalTargetsAndSelection() {
        final InputField target = new InputField();
        final var focus = new Focus(target).toJsonObject();
        assertEquals("focus widget", focus.get("action").stringValue());
        assertEquals(target.getId().toString(), focus.get("target").stringValue());
        assertEquals("scroll to widget", new ScrollIntoView(target).getAction());
        final var select = new SelectText(target, 1, 4).toJsonObject();
        assertEquals("select text", select.get("action").stringValue());
        assertEquals(1, select.get("start").intValue());
        assertEquals(4, select.get("end").intValue());
        assertThrows(IllegalArgumentException.class, () -> new SelectText(target, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new SelectText(target, 2, 1));
        assertThrows(IllegalArgumentException.class, () -> new SelectText(target, 0, 65537));
    }

    /**
     * Encodes insertion, wrapping and line prefixes without server-side offsets.
     */
    @Test
    public void serializesEditsOfTheBrowserSelection() {
        final TextArea editor = new TextArea();
        final var insert = EditSelection.insert(editor, "текст🙂", true).toJsonObject();
        assertEquals("edit selection", insert.get("action").stringValue());
        assertEquals(editor.getId().toString(), insert.get("target").stringValue());
        assertEquals("insert", insert.get("operation").stringValue());
        assertEquals("текст🙂", insert.get("text").stringValue());
        assertEquals(true, insert.get("reveal").booleanValue());
        final var wrap = EditSelection.wrap(editor, "**", "**", false).toJsonObject();
        assertEquals("wrap", wrap.get("operation").stringValue());
        assertEquals("**", wrap.get("text").stringValue());
        assertEquals("**", wrap.get("suffix").stringValue());
        assertEquals(false, wrap.get("reveal").booleanValue());
        final var prefix = EditSelection.prefixLines(editor, "> ", false).toJsonObject();
        assertEquals("prefix lines", prefix.get("operation").stringValue());
        assertEquals("> ", prefix.get("text").stringValue());
        assertThrows(NullPointerException.class, () -> EditSelection.insert(editor, null, true));
        assertThrows(NullPointerException.class,
            () -> EditSelection.wrap(editor, "a", null, false));
        assertThrows(IllegalArgumentException.class, () -> EditSelection.insert(editor, "", true));
        assertThrows(IllegalArgumentException.class,
            () -> EditSelection.wrap(editor, "", "", true));
        assertThrows(IllegalArgumentException.class,
            () -> EditSelection.prefixLines(editor, "a" + (char) 10, false));
        assertThrows(IllegalArgumentException.class,
            () -> EditSelection.insert(editor, "a".repeat(65537), false));
        assertThrows(IllegalArgumentException.class,
            () -> EditSelection.insert(editor, String.valueOf((char) 0xd800), false));
    }

    /**
     * Debounce is explicit, bounded and inherited by multiline editors.
     */
    @Test
    public void configuresBoundedDebounceWithoutChangingTheModel() {
        final TextArea field = new TextArea("original");
        final var sandbox = WidgetSandbox.open(field);
        sandbox.clearUpdates();
        assertThrows(IllegalArgumentException.class, () -> field.setInputDebounce(-1));
        assertThrows(IllegalArgumentException.class, () -> field.setInputDebounce(2001));
        assertEquals(0, sandbox.drainUpdates().size());
        field.setInputDebounce(200);
        final var updates = WidgetSandbox.findUpdates(sandbox.drainUpdates(),
            "set input debounce", field);
        assertEquals(1, updates.size());
        assertEquals(200, updates.get(0).get("milliseconds").intValue());
        assertEquals("original", field.getText());
    }
}
