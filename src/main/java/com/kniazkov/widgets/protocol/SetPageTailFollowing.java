/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.protocol;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.common.RMId;

/**
 * Enables or disables following the page bottom when a particular panel grows.
 */
public final class SetPageTailFollowing extends Update {
    /**
     * Whether the panel is the page's follow target.
     */
    private final boolean enabled;

    /**
     * Creates a page tail configuration update.
     *
     * @param panel the panel that owns the growing list
     * @param enabled whether to follow appends to this panel
     */
    public SetPageTailFollowing(final RMId panel, final boolean enabled) {
        super(panel);
        this.enabled = enabled;
    }

    @Override
    public Update clone() {
        return new SetPageTailFollowing(this.getWidgetId(), this.enabled);
    }

    @Override
    protected String getAction() {
        return "set page tail following";
    }

    @Override
    protected void fillJsonObject(final JsonObject obj) {
        obj.addBoolean("enabled", this.enabled);
    }
}
