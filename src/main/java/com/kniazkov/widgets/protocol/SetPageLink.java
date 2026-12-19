/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.protocol;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.common.RMId;

/**
 * Registers an address alias scoped to one page runtime, or removes the alias.
 */
public final class SetPageLink extends Update {
    /**
     * Canonical root-relative address.
     */
    private final String href;
    /**
     * Whether to outline the target briefly on navigation.
     */
    private final boolean highlight;
    /**
     * Whether this update removes the address alias.
     */
    private final boolean remove;

    /**
     * Creates an address alias update.
     *
     * @param target mounted target or root ID for removal
     * @param href canonical root-relative address
     * @param highlight whether to outline the target
     * @param remove whether to remove the alias
     */
    public SetPageLink(RMId target, String href, boolean highlight, boolean remove) {
        super(target);
        this.href = href;
        this.highlight = highlight;
        this.remove = remove;
    }

    @Override
    public Update clone() {
        return new SetPageLink(getWidgetId(), href, highlight, remove);
    }

    @Override
    protected String getAction() {
        return "set page link";
    }

    @Override
    protected void fillJsonObject(JsonObject json) {
        json.addString("href", href);
        json.addBoolean("highlight", highlight);
        json.addBoolean("remove", remove);
    }
}
