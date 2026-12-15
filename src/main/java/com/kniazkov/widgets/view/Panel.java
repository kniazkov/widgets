/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.widgets.controller.HandlesPointerEvents;
import com.kniazkov.widgets.protocol.AppendChild;
import com.kniazkov.widgets.protocol.InsertChild;
import com.kniazkov.widgets.protocol.RemoveChild;
import com.kniazkov.widgets.protocol.SetPageTailFollowing;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A general-purpose block-level container for composing groups of block widgets.
 * A panel is rendered as a block element and may itself be nested in any
 * {@link BlockContainer}.
 */
public class Panel extends BlockWidget<PanelStyle> implements BlockContainer,
        HasBgColor, HasBorder, HasWidth, HasHeight, HasMargin, HasPadding,
        HandlesPointerEvents, HasBoxShadow, HasCursor, HasTransition, HasBoxSizing,
        HasHiddenState {
    /**
     * Returns the default style instance used by panels.
     *
     * @return the singleton default {@link PanelStyle} instance
     */
    public static PanelStyle getDefaultStyle() {
        return PanelStyle.DEFAULT;
    }

    /**
     * Child widgets.
     */
    private final List<BlockWidget<?>> children = new ArrayList<>();

    /**
     * Creates an empty panel with the default style.
     */
    public Panel() {
        super(getDefaultStyle());
    }

    /**
     * Creates a panel containing the specified block widgets.
     *
     * @param children the initial child widgets, in display order
     */
    public Panel(final BlockWidget<?>... children) {
        this(getDefaultStyle(), children);
    }

    /**
     * Creates an empty panel with the specified style.
     *
     * @param style the panel style to use
     */
    public Panel(final PanelStyle style) {
        super(style);
    }

    /**
     * Creates a panel with the specified style and child widgets.
     *
     * @param style the panel style to use
     * @param children the initial child widgets, in display order
     */
    @SuppressWarnings("this-escape")
    public Panel(final PanelStyle style, final BlockWidget<?>... children) {
        /*
         * Construction attaches the initial children before this instance is published.
         */
        super(style);
        this.validateChildren(children);
        for (final BlockWidget<?> child : children) {
            this.appendChild(child);
        }
    }

    @Override
    public int getChildCount() {
        return this.children.size();
    }

    @Override
    public BlockWidget<?> getChild(final int index) throws IndexOutOfBoundsException {
        return this.children.get(index);
    }

    @Override
    public void add(final BlockWidget<?> widget) {
        this.appendChild(widget);
    }

    /**
     * Inserts a block before the child at the given index, or appends it at the end.
     * A block already in this panel must be reordered with {@link #move(int, int)}.
     *
     * @param index insertion position from zero through the current child count
     * @param widget block to insert
     * @throws IndexOutOfBoundsException when the insertion position is invalid
     * @throws IllegalArgumentException when the block cannot attach to this panel
     */
    public void insert(final int index, final BlockWidget<?> widget) {
        if (index < 0 || index > this.children.size()) {
            throw new IndexOutOfBoundsException("Invalid block insertion index: " + index);
        }
        Objects.requireNonNull(widget, "widget").validateAttachment(this);
        this.children.add(index, widget);
        widget.attachTo(this, () -> new InsertChild(widget.getId(), this.getId(), index));
    }

    /**
     * Moves an existing block to its final index without detaching it.
     * Moving a block to its current position does not send a browser update.
     *
     * @param from original zero-based position
     * @param to final zero-based position
     * @throws IndexOutOfBoundsException when either position does not exist
     * @throws IllegalStateException when this panel has been disposed
     */
    public void move(final int from, final int to) {
        this.requireUsable();
        Objects.checkIndex(from, this.children.size());
        Objects.checkIndex(to, this.children.size());
        if (from == to) {
            return;
        }
        final BlockWidget<?> widget = this.children.remove(from);
        this.children.add(to, widget);
        /*
         * InsertChild chooses the reference child in the old DOM order, before the move.
         */
        final int insertionIndex = from < to ? to + 1 : to;
        this.pushUpdate(new InsertChild(widget.getId(), this.getId(), insertionIndex));
    }

    /**
     * Appends a child without dispatching to an overridable method from a constructor.
     *
     * @param widget the child widget
     */
    private void appendChild(final BlockWidget<?> widget) {
        Objects.requireNonNull(widget, "widget").validateAttachment(this);
        this.children.add(widget);
        widget.attachTo(this, () -> new AppendChild(widget.getId(), this.getId()));
    }

    @Override
    public void remove(final Widget<?> widget) {
        if (this.children.remove(widget)) {
            this.pushUpdate(new RemoveChild(widget.getId(), this.getId()));
            widget.detachFrom(this);
        }
    }

    /**
     * Opts this panel into following the bottom of the page on append.
     * The browser follows only if the reader was already near the page bottom
     * before the append; the entire page is measured, including any form below
     * this panel. Choose one growing list per page. The last enabled panel wins.
     *
     * @param enabled whether to follow appends to this panel
     * @return this panel
     */
    public Panel setFollowPageTail(final boolean enabled) {
        this.requireUsable();
        this.pushUpdate(new SetPageTailFollowing(this.getId(), enabled));
        return this;
    }

    @Override
    public String getType() {
        return "panel";
    }
}
