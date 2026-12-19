/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import org.junit.Test;
import static org.junit.Assert.assertThrows;

/**
 * Tests the supported declaration API for same-page links.
 */
public final class PageLinkTest {
    /**
     * Rejects invalid addresses and targets not attached to the current root.
     */
    @Test
    public void onlyAttachedTargetsAndCanonicalQueryAddressesAreAccepted() {
        final var root = new RootWidget();
        final var target = new Section(new TextWidget("Target"));
        final String address = "/discussion?section=3&item=99";
        assertThrows(IllegalArgumentException.class,
                () -> root.registerPageLink(address, target, true));
        root.add(target);
        root.registerPageLink(address, target, true);
        root.unregisterPageLink(address);
        assertThrows(IllegalArgumentException.class,
                () -> new RootWidget().registerPageLink(address, target, true));
        for (String noncanonical : new String[] {
                "/discussion", "/discussion?", "/other/../discussion?item=1",
                "https://example.com/discussion?item=1", "/discussion?item=1#position"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> root.registerPageLink(noncanonical, target, false));
        }
        target.dispose();
        assertThrows(IllegalArgumentException.class,
                () -> root.registerPageLink(address, target, true));
    }
}
