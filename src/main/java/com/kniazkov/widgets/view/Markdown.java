/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.widgets.common.Color;
import com.kniazkov.widgets.model.Model;
import com.kniazkov.widgets.protocol.SetMarkdownPresentation;
import java.util.Objects;

/**
 * A block of Markdown backed by an ordinary reactive string model.
 * Supports headings, paragraphs, lists, quotes, separators, emphasis, code and links.
 * Raw HTML is displayed literally; images are unsupported. Short-message extensions are
 * opt-in via {@link #setMode(Mode)}.
 * Font size is the base size: headings and spacing scale proportionally in the browser.
 */
public final class Markdown extends BlockWidget<MarkdownStyle>
        implements HasStyledText, HasColor, HasMargin, HasPadding, HasHiddenState {
    /**
     * Selects the document or short-message Markdown rules.
     */
    public enum Mode {
        /**
         * Existing document syntax and soft line wrapping.
         */
        DOCUMENT,

        /**
         * Visible line breaks, underline, spoilers and single-marker quotations.
         */
        SHORT_MESSAGE
    }

    /**
     * Rendering rules for this view.
     */
    private Mode mode = Mode.DOCUMENT;

    /**
     * Short-message quote color, or null to inherit the text color.
     */
    private Color quoteColor;

    /**
     * Returns the shared default style.
     *
     * @return default Markdown style
     */
    public static MarkdownStyle getDefaultStyle() {
        return MarkdownStyle.DEFAULT;
    }

    /**
     * Creates an empty document.
     */
    public Markdown() {
        this("");
    }

    /**
     * Creates a document with the default style.
     *
     * @param text Markdown source
     */
    public Markdown(final String text) {
        this(getDefaultStyle(), text);
    }

    /**
     * Creates a document bound to a reactive source.
     *
     * @param model Markdown source model
     */
    public Markdown(final Model<String> model) {
        this(getDefaultStyle(), model);
    }

    /**
     * Creates a styled document.
     *
     * @param style base typography and block spacing
     * @param text Markdown source
     */
    public Markdown(final MarkdownStyle style, final String text) {
        super(style);
        this.setText(text);
    }

    /**
     * Creates a styled document bound to a reactive source.
     *
     * @param style base typography and block spacing
     * @param model Markdown source model
     */
    public Markdown(final MarkdownStyle style, final Model<String> model) {
        super(style);
        this.setTextModel(model);
    }

    /**
     * Returns the active Markdown rules.
     *
     * @return rendering mode
     */
    public Mode getMode() {
        return this.mode;
    }

    /**
     * Selects the Markdown rules without changing the source model.
     *
     * @param mode rendering mode
     */
    public void setMode(final Mode mode) {
        this.requireUsable();
        final Mode checked = Objects.requireNonNull(mode, "mode");
        if (checked != this.mode) {
            this.mode = checked;
            this.updatePresentation();
        }
    }

    /**
     * Sets the text and border color of short-message quotations.
     *
     * @param color quote color, or null to inherit the widget's text color
     */
    public void setQuoteColor(final Color color) {
        this.requireUsable();
        if (!Objects.equals(color, this.quoteColor)) {
            this.quoteColor = color;
            this.updatePresentation();
        }
    }

    /**
     * Queues the complete view configuration.
     */
    private void updatePresentation() {
        this.pushUpdate(new SetMarkdownPresentation(this.getId(),
            this.mode == Mode.SHORT_MESSAGE, this.quoteColor));
    }

    @Override
    public String getType() {
        return "markdown";
    }
}
