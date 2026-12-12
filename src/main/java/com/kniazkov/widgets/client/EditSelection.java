/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.client;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.view.InputField;
import java.util.Objects;

/**
 * Edits the browser's current selection, including text not yet sent to the server.
 */
public final class EditSelection implements OnClient {
    /**
     * Default protocol limit in UTF-16 code units, including inserted text.
     */
    private static final int MAX_LENGTH = 65536;

    /**
     * Target identity, without retaining the page.
     */
    private final String target;

    /**
     * Operation known to the browser dispatcher.
     */
    private final String operation;

    /**
     * Inserted text, leading marker, or line prefix.
     */
    private final String text;

    /**
     * Trailing marker, only present for a wrap.
     */
    private final String suffix;

    /**
     * Whether to focus the editor and bring it into view.
     */
    private final boolean reveal;

    /**
     * @param target same-page text editor
     * @param operation insertion, wrapping or line prefix
     * @param text inserted text or prefix
     * @param suffix optional trailing marker
     * @param reveal whether to refocus and scroll
     */
    private EditSelection(final InputField target, final String operation, final String text,
            final String suffix, final boolean reveal) {
        this.target = Objects.requireNonNull(target, "target").getId().toString();
        this.operation = operation;
        this.text = checked(text);
        this.suffix = suffix == null ? null : checked(suffix);
        this.reveal = reveal;
    }

    /**
     * Replaces the current selection, or inserts at the caret, then places the caret after it.
     *
     * @param target same-page text editor
     * @param text nonempty inserted text
     * @param reveal whether to focus and scroll the editor into view
     * @return declarative edit action
     */
    public static EditSelection insert(final InputField target, final String text,
            final boolean reveal) {
        if (Objects.requireNonNull(text, "text").isEmpty()) {
            throw new IllegalArgumentException("Inserted text must not be empty");
        }
        return new EditSelection(target, "insert", text, null, reveal);
    }

    /**
     * Wraps the selected text, continuing to select that text. A collapsed caret stays
     * between the markers.
     *
     * @param target same-page text editor
     * @param before first marker
     * @param after second marker
     * @param reveal whether to focus and scroll the editor into view
     * @return declarative edit action
     */
    public static EditSelection wrap(final InputField target, final String before,
            final String after, final boolean reveal) {
        Objects.requireNonNull(after, "after");
        if (Objects.requireNonNull(before, "before").isEmpty() && after.isEmpty()) {
            throw new IllegalArgumentException("At least one marker must not be empty");
        }
        return new EditSelection(target, "wrap", before, after, reveal);
    }

    /**
     * Prefixes every line touched by the selection, or the current line for a collapsed caret.
     * If the selection ends just after a line break, the untouched next line is not prefixed.
     *
     * @param target same-page text editor
     * @param prefix nonempty text without a line break
     * @param reveal whether to focus and scroll the editor into view
     * @return declarative edit action
     */
    public static EditSelection prefixLines(final InputField target, final String prefix,
            final boolean reveal) {
        if (Objects.requireNonNull(prefix, "prefix").isEmpty()
                || prefix.indexOf('\n') >= 0 || prefix.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Line prefix must be nonempty and single-line");
        }
        return new EditSelection(target, "prefix lines", prefix, null, reveal);
    }

    /**
     * Checks the text size and prevents isolated UTF-16 surrogates in the payload.
     *
     * @param value supplied text
     * @return checked text
     */
    private static String checked(final String value) {
        if (value.length() > MAX_LENGTH || value.codePoints()
                .anyMatch(point -> point >= Character.MIN_SURROGATE
                    && point <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException("Invalid edit text");
        }
        return value;
    }

    @Override
    public String getAction() {
        return "edit selection";
    }

    @Override
    public void fillJsonObject(final JsonObject object) {
        object.addString("target", this.target);
        object.addString("operation", this.operation);
        object.addString("text", this.text);
        object.addBoolean("reveal", this.reveal);
        if (this.suffix != null) {
            object.addString("suffix", this.suffix);
        }
    }
}
