/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.protocol;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.common.RMId;

/**
 * A one-time request to show a particular widget in the current page.
 */
public final class ScrollPageToWidget extends Update {
    /**
     * Whether the browser should briefly outline the target.
     */
    private final boolean highlight;

    /**
     * Creates a scroll command.
     *
     * @param target ID of the attached target widget
     * @param highlight whether to outline the widget
     */
    public ScrollPageToWidget(final RMId target, final boolean highlight) {
        super(target);
        this.highlight = highlight;
    }

    @Override
    public Update clone() {
        return new ScrollPageToWidget(this.getWidgetId(), this.highlight);
    }

    @Override
    protected String getAction() {
        return "scroll page to widget";
    }

    @Override
    protected void fillJsonObject(final JsonObject obj) {
        obj.addBoolean("highlight", this.highlight);
    }
}
