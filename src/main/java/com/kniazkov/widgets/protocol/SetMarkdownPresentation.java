/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.protocol;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.common.Color;
import com.kniazkov.widgets.common.RMId;

/**
 * Configures the Markdown rules and optional quote color for a single view.
 */
public final class SetMarkdownPresentation extends Update {
    /**
     * Whether to use short-message rules.
     */
    private final boolean shortMessage;

    /**
     * Quote text and border color, or null for the inherited text color.
     */
    private final Color quoteColor;

    /**
     * @param widget Markdown view identity
     * @param shortMessage whether to enable short-message extensions
     * @param quoteColor optional explicit quote color
     */
    public SetMarkdownPresentation(final RMId widget, final boolean shortMessage,
            final Color quoteColor) {
        super(widget);
        this.shortMessage = shortMessage;
        this.quoteColor = quoteColor;
    }

    @Override
    public Update clone() {
        return new SetMarkdownPresentation(this.getWidgetId(), this.shortMessage, this.quoteColor);
    }

    @Override
    protected String getAction() {
        return "set markdown presentation";
    }

    @Override
    protected void fillJsonObject(final JsonObject object) {
        object.addBoolean("shortMessage", this.shortMessage);
        if (this.quoteColor != null) {
            object.addElement("quoteColor", this.quoteColor.toJsonObject());
        }
    }
}
