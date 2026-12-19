/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.model.Model;
import com.kniazkov.widgets.model.StringModel;
import com.kniazkov.widgets.common.RMId;
import com.kniazkov.widgets.protocol.AppendChild;
import com.kniazkov.widgets.protocol.RemoveChild;
import com.kniazkov.widgets.protocol.ResetClient;
import com.kniazkov.widgets.protocol.ScrollPageToWidget;
import com.kniazkov.widgets.protocol.SetPageLink;
import java.net.URI;
import com.kniazkov.widgets.protocol.ClearPageCache;
import com.kniazkov.widgets.protocol.Update;
import java.util.ArrayList;
import java.util.Collections;
import java.util.WeakHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The root widget of a user interface hierarchy.
 * A {@code RootWidget} serves as the top-level container for all other widgets in the UI tree.
 * It manages a collection of {@link BlockWidget block widgets} that form the visible structure
 * of the interface. The root itself cannot have a parent container and represents the logical
 * entry point for traversing or updating the widget tree.
 */
public final class RootWidget extends Widget<RootWidgetStyle>
        implements TypedContainer<BlockWidget<?>>, HasBgColor {
    /**
     * Returns the default style instance used by root widget.
     *
     * @return the singleton default {@link RootWidgetStyle} instance
     */
    public static RootWidgetStyle getDefaultStyle() {
        return RootWidgetStyle.DEFAULT;
    }

    /**
     * List of child widgets.
     */
    final List<BlockWidget<?>> children = new ArrayList<>();

    /**
     * Immutable application configuration shared by the complete widget tree.
     */
    private final Options options;

    /**
     * Server-owned budget shared by all roots of one Application.
     */
    private final UploadRegistry uploadRegistry;

    /**
     * Terminal upload disposal flag, visible to the resource sweeper.
     */
    private volatile boolean uploadsClosed;

    /**
     * Client-owned widget instances, including detached subtrees still in application use.
     */
    private final Set<Widget<?>> owned = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Shared budget lock does not hold model or page monitors.
     */
    private final Object bufferBudget = new Object();

    /**
     * Coalesced push invalidation generation; reading it never acquires a widget monitor.
     */
    private final java.util.concurrent.atomic.AtomicLong changeRevision =
        new java.util.concurrent.atomic.AtomicLong();

    /**
     * @return monotonic invalidation generation, not an update ACK or replay checkpoint
     */
    public long getChangeRevision() {
        return this.changeRevision.get();
    }

    /**
     * Mounted widgets with pending changes; guarded by bufferBudget, never a widget lock.
     */
    private final Set<Widget<?>> dirty = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * @param widget mounted widget with pending changes
     */
    void markDirty(final Widget<?> widget) {
        synchronized (this.bufferBudget) {
            this.dirty.add(widget);
            this.changeRevision.incrementAndGet();
        }
    }

    /**
     * @param widget widget whose mounted queue is no longer pending
     */
    void clearDirty(final Widget<?> widget) {
        synchronized (this.bufferBudget) {
            this.dirty.remove(widget);
        }
    }

    /**
     * Counts pending raw updates before collection.
     */
    private int bufferedCount;

    /**
     * Charged bytes awaiting collection.
     */
    private long bufferedSize;

    /**
     * An update was dropped; partial replay is no longer safe.
     */
    private boolean bufferOverflow;

    /**
     * @param updates additional raw updates
     * @param bytes their budget cost
     * @return whether the budget accepted the additions
     */
    boolean retainBuffered(final int updates, final long bytes) {
        synchronized (this.bufferBudget) {
            final var limits = this.options.getProtocolLimits();
            if (this.bufferOverflow
                    || updates > limits.pendingUpdates() - this.bufferedCount
                    || bytes > limits.pendingBytes() - this.bufferedSize) {
                this.bufferOverflow = true;
            this.changeRevision.incrementAndGet();
                return false;
            }
            this.bufferedCount += updates;
            this.bufferedSize += bytes;
            return true;
        }
    }

    /**
     * @param updates removed raw updates
     * @param bytes removed budget cost
     */
    void releaseBuffered(final int updates, final long bytes) {
        synchronized (this.bufferBudget) {
            this.bufferedCount -= updates;
            this.bufferedSize -= bytes;
        }
    }

    /**
     * Includes overflow that occurred while a subtree had no root.
     */
    void markBufferOverflow() {
        synchronized (this.bufferBudget) {
            this.bufferOverflow = true;
            this.changeRevision.incrementAndGet();
        }
    }

    /**
     * @return whether the raw buffer needs a fresh page snapshot
     */
    public boolean hasBufferOverflow() {
        synchronized (this.bufferBudget) {
            return this.bufferOverflow;
        }
    }

    /**
     * Records ownership of an attached widget without prolonging its lifetime.
     *
     * @param widget owned widget
     */
    synchronized void trackOwned(final Widget<?> widget) {
        this.owned.add(widget);
        widget.setLifecycleOwner(this);
    }

    /**
     * Registers a page-owned cleanup, also run if the page fails during creation.
     *
     * @param action operation that releases a page resource
     */
    public void onClose(final Runnable action) {
        this.onRetire(action);
    }

    /**
     * Samples fixed numeric gauges. May walk owned widgets; do not call per HTTP request.
     * @return immutable widget and raw queue counts, without identities or model values
     */
    public synchronized java.util.Map<String, Long> getDiagnostics() {
        final long widgets = this.owned.stream().filter(widget -> !widget.isRetired()
            && widget.getRootWidget().orElse(null) == this).count();
        synchronized (this.bufferBudget) {
            return java.util.Map.of("widgets", widgets + (this.isRetired() ? 0 : 1),
                "bufferedUpdates", (long) this.bufferedCount,
                "bufferedUpdateBytes", this.bufferedSize, "dirtyWidgets", (long) this.dirty.size());
        }
    }

    /**
     * Applies a short UI update in the same page context as browser synchronization.
     * Do not block, decode files or wait for another worker inside this action.
     *
     * @param action update of page-owned widgets or models
     * @return false if the page is already closing
     */
    public synchronized boolean execute(final Runnable action) {
        Objects.requireNonNull(action, "action");
        if (this.uploadsClosed) {
            return false;
        }
        action.run();
        return true;
    }

    /**
     * Ends this page's subscriptions, queued updates and uploads.
     */
    public void closePage() {
        final List<Widget<?>> widgets;
        synchronized (this) {
            this.uploadsClosed = true;
            widgets = List.copyOf(this.owned);
            this.owned.clear();
            this.children.clear();
        }
        this.closeUploads();
        this.retire();
        widgets.stream().filter(widget -> widget.belongsTo(this)).forEach(Widget::retire);
    }

    /**
     * Constructor.
     *
     */
    public RootWidget() {
        this(new Options.Builder().build());
    }

    /**
     * Creates an empty root widget with the specified application configuration.
     *
     * @param options immutable application configuration
     */
    public RootWidget(final Options options) {
        this(options, new UploadRegistry(options));
    }

    /**
     * Creates a root with an application-wide upload budget.
     * @param options immutable configuration
     * @param registry shared server upload resources
     */
    public RootWidget(final Options options, final UploadRegistry registry) {
        super(getDefaultStyle());
        this.uploadRegistry = Objects.requireNonNull(registry);
        this.options = Objects.requireNonNull(options, "Options must not be null");
        this.setLifecycleOwner(this);
        this.resetMetadata();
    }

    /**
     * Returns server-owned resource registry for this root.
     * @return server-owned resource registry for this root
     */
    public UploadRegistry getUploadRegistry() {
        return this.uploadRegistry;
    }

    /**
     * Permanently disposes all upload data belonging to this client, even detached widgets.
     */
    public void closeUploads() {
        this.uploadsClosed = true;
        this.uploadRegistry.closeRoot(this);
    }

    /**
     * Returns whether this client's upload resources have been disposed.
     * @return whether this client's upload resources have been disposed
     */
    boolean areUploadsClosed() {
        return this.uploadsClosed;
    }

    /**
     * Creates a root widget containing the specified block widgets.
     *
     * @param children the initial child widgets, in display order
     */
    public RootWidget(final BlockWidget<?>... children) {
        this();
        this.validateChildren(children);
        for (final BlockWidget<?> child : children) {
            this.appendChild(child);
        }
    }

    /**
     * Returns the immutable application configuration for this widget tree.
     *
     * @return application options
     */
    public Options getOptions() {
        return this.options;
    }

    /**
     * Returns this page's effective title model, initialized from Options.
     *
     * @return reactive metadata model
     */
    public Model<String> getTitleModel() {
        return this.getModel(State.ANY, Property.DOCUMENT_TITLE);
    }

    /**
     * Binds this page's title to a reactive model.
     *
     * @param model page metadata; empty text removes the corresponding element
     */
    public void setTitleModel(final Model<String> model) {
        this.setModel(State.ANY, Property.DOCUMENT_TITLE, Objects.requireNonNull(model));
    }

    /**
     * Returns this page's effective title.
     *
     * @return metadata text
     */
    public String getTitle() {
        return this.getTitleModel().getData();
    }

    /**
     * Changes this page's title in the browser, including subsequent reactive updates.
     *
     * @param value plain text; empty text removes the corresponding element
     */
    public void setTitle(final String value) {
        this.getTitleModel().setData(Objects.requireNonNull(value));
    }

    /**
     * Restores the application's title and detaches any previously bound model.
     */
    public void resetTitle() {
        this.setTitleModel(new StringModel(this.options.getTitle()));
    }

    /**
     * Returns this page's effective description model, initialized from Options.
     *
     * @return reactive metadata model
     */
    public Model<String> getDescriptionModel() {
        return this.getModel(State.ANY, Property.DOCUMENT_DESCRIPTION);
    }

    /**
     * Binds this page's description to a reactive model.
     *
     * @param model page metadata; empty text removes the corresponding element
     */
    public void setDescriptionModel(final Model<String> model) {
        this.setModel(State.ANY, Property.DOCUMENT_DESCRIPTION, Objects.requireNonNull(model));
    }

    /**
     * Returns this page's effective description.
     *
     * @return metadata text
     */
    public String getDescription() {
        return this.getDescriptionModel().getData();
    }

    /**
     * Changes this page's description in the browser, including subsequent reactive updates.
     *
     * @param value plain text; empty text removes the corresponding element
     */
    public void setDescription(final String value) {
        this.getDescriptionModel().setData(Objects.requireNonNull(value));
    }

    /**
     * Restores the application's description and detaches any previously bound model.
     */
    public void resetDescription() {
        this.setDescriptionModel(new StringModel(this.options.getDescription()));
    }

    /**
     * Returns this page's effective robots model, initialized from Options.
     *
     * @return reactive metadata model
     */
    public Model<String> getRobotsModel() {
        return this.getModel(State.ANY, Property.DOCUMENT_ROBOTS);
    }

    /**
     * Binds this page's robots to a reactive model.
     *
     * @param model page metadata; empty text removes the corresponding element
     */
    public void setRobotsModel(final Model<String> model) {
        this.setModel(State.ANY, Property.DOCUMENT_ROBOTS, Objects.requireNonNull(model));
    }

    /**
     * Returns this page's effective robots.
     *
     * @return metadata text
     */
    public String getRobots() {
        return this.getRobotsModel().getData();
    }

    /**
     * Changes this page's robots in the browser, including subsequent reactive updates.
     *
     * @param value plain text; empty text removes the corresponding element
     */
    public void setRobots(final String value) {
        this.getRobotsModel().setData(Objects.requireNonNull(value));
    }

    /**
     * Restores the application's robots and detaches any previously bound model.
     */
    public void resetRobots() {
        this.setRobotsModel(new StringModel(this.options.getRobots()));
    }

    /**
     * Restores all page-specific metadata to the immutable application defaults.
     */
    public void resetMetadata() {
        this.resetTitle();
        this.resetDescription();
        this.resetRobots();
    }

    /**
     * Collects outgoing updates and records that this runtime owns every exported widget.
     *
     * @param pending destination for updates, in protocol order
     */
    public void collectBrowserUpdates(final Set<Update> pending) {
        final List<Widget<?>> changed;
        synchronized (this.bufferBudget) {
            changed = List.copyOf(this.dirty);
            this.dirty.clear();
        }
        for (final Widget<?> widget : changed) {
            widget.collectMountedUpdates(this, pending);
        }
    }

    @Override
    public Optional<RootWidget> getRootWidget() {
        return Optional.of(this);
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

    @Override
    public String getType() {
        return "root";
    }

    @Override
    public void remove() {
        this.pushUpdate(new ResetClient());
    }

    /**
     * Discards retained pages in this browser after a change of authentication or permissions.
     * Call this before rebuilding the current page or navigating after login or logout.
     * Other open tabs discard their caches and rebuild their active pages as well.
     */
    public void clearPageCache() {
        this.pushUpdate(new ClearPageCache());
    }

    /**
     * Requests immediate client-side navigation to the specified page.
     *
     * @param href the target page URL to navigate to
     */
    public void goToPage(final String href) {
        goToPage(href, false);
    }

    /**
     * Navigates to a page, optionally replacing and discarding the current history entry.
     * Use replacement after completing a form that must not be restored with Back.
     *
     * @param href target page URL
     * @param replace whether to replace the current history entry
     */
    public void goToPage(final String href, final boolean replace) {
        this.pushUpdate(new GoToPage(href, replace));
    }

    /**
     * Requests the client to open the specified page in a new browser tab.
     *
     * @param href the target page URL to open
     */
    public void openPageInNewTab(final String href) {
        this.pushUpdate(new OpenPageInNewTab(href));
    }

    /**
     * Declares a query address whose ordinary links can reveal an attached target on this page.
     * The browser handles it locally only on the same route and while that target is mounted.
     * A real link still points at the same address for a new tab or a direct request.
     *
     * @param href canonical root-relative address on the current route, with query and no fragment
     * @param target attached target from this page
     * @param highlight whether to outline the target briefly
     */
    public void registerPageLink(final String href, final Widget<?> target,
            final boolean highlight) {
        final String address = pageLinkAddress(href);
        if (Objects.requireNonNull(target).getRootWidget().orElse(null) != this
                || target.isRetired()) {
            throw new IllegalArgumentException("Page-link target must be attached to this page");
        }
        this.pushUpdate(new SetPageLink(target.getId(), address, highlight, false));
    }

    /**
     * Removes an address alias for subsequent clicks. The original link still navigates normally.
     * @param href address used for registration
     */
    public void unregisterPageLink(final String href) {
        this.pushUpdate(new SetPageLink(this.getId(), pageLinkAddress(href), false, true));
    }

    /**
     * Checks that the address can be compared without redirecting or guessing its normalization.
     *
     * @param href address proposed by the application
     * @return validated address
     */
    private static String pageLinkAddress(final String href) {
        final URI uri = URI.create(Objects.requireNonNull(href));
        if (href.length() > 4096 || !href.startsWith("/") || href.startsWith("//")
                || uri.getRawAuthority() != null || uri.getRawFragment() != null
                || uri.getRawQuery() == null
                || uri.getRawQuery().isEmpty() || uri.getRawPath().contains("%")
                || href.indexOf('\'') >= 0 || !href.equals(uri.normalize().toASCIIString())) {
            throw new IllegalArgumentException("Expected a canonical root-relative query address");
        }
        return href;
    }

    /**
     * Scrolls to an attached widget on this page after its browser updates have been applied.
     *
     * @param target widget owned by and currently attached to this page
     * @throws IllegalArgumentException if the target is detached or belongs to another page
     */
    public void scrollIntoView(final Widget<?> target) {
        this.scrollIntoView(target, false);
    }

    /**
     * Scrolls once to an attached widget, optionally drawing a temporary outline in the browser.
     * Invoke after adding the target; the highlight does not change the widget's style.
     *
     * @param target widget owned by and currently attached to this page
     * @param highlight whether to briefly highlight the widget after scrolling
     * @throws IllegalArgumentException if the target is detached or belongs to another page
     */
    public void scrollIntoView(final Widget<?> target, final boolean highlight) {
        if (Objects.requireNonNull(target, "target").getRootWidget().orElse(null) != this
                || target.isRetired()) {
            throw new IllegalArgumentException("Scroll target must be attached to this page");
        }
        this.pushUpdate(new ScrollPageToWidget(target.getId(), highlight));
    }

    /**
     * Requests a short browser beep (880 Hz, 120 ms, volume 0.15).
     * Sound requires browser permission, normally unlocked by a click, tap or key press.
     * Blocked sounds are discarded, not replayed after a later interaction.
     */
    public void beep() {
        this.beep(880, 120, 0.15);
    }

    /**
     * Requests a synthesized sine tone in the active page. A new beep replaces a playing one.
     * Unsupported or blocked audio is silently skipped and does not interrupt UI updates.
     *
     * @param frequency frequency from 20 to 20000 Hz
     * @param duration duration from 10 to 5000 milliseconds
     * @param volume finite gain from 0 to 1; zero is silent
     * @throws IllegalArgumentException if any argument is outside its range
     */
    public void beep(final int frequency, final int duration, final double volume) {
        this.pushUpdate(new com.kniazkov.widgets.protocol.Beep(frequency, duration, volume));
    }

    /**
     * Sends a small file to the current browser without a public HTTP URL.
     * The application must check permissions before calling; the file is not stored on the server.
     * The browser may require the user's permission to download the file.
     *
     * @param name safe file name without a path
     * @param contentType MIME type without parameters
     * @param content content between 1 byte and 5 MiB
     * @throws IllegalArgumentException if the arguments do not satisfy the constraints
     */
    public void downloadFile(final String name, final String contentType, final byte[] content) {
        this.pushUpdate(new com.kniazkov.widgets.protocol.DownloadFile(name, contentType, content));
    }

    /**
     * Instruction sent to the client to trigger an immediate navigation to another page.
     */
    private static final class GoToPage extends Update {

        /**
         * Target page URL.
         */
        private final String href;

        /**
         * Whether navigation discards the current history entry.
         */
        private final boolean replace;

        /**
         * Creates a new navigation instruction that redirects the client to the specified URL.
         *
         * @param href the target page URL to navigate to
         * @param replace whether to replace the current history entry
         */
        public GoToPage(final String href, final boolean replace) {
            super(RMId.INVALID);
            this.href = href;
            this.replace = replace;
        }

        @Override
        public Update clone() {
            return new GoToPage(this.href, this.replace);
        }

        @Override
        protected String getAction() {
            return "go to page";
        }

        @Override
        protected void fillJsonObject(final JsonObject obj) {
            obj.addString("href", this.href);
            if (this.replace) {
                obj.addBoolean("replace", true);
            }
        }
    }

    /**
     * Instruction sent to the client to open a page in a new browser tab.
     */
    private static final class OpenPageInNewTab extends Update {
        /**
         * Target page URL.
         */
        private final String href;

        /**
         * Creates an instruction that opens the specified URL in a new tab.
         *
         * @param href the target page URL to open
         */
        private OpenPageInNewTab(final String href) {
            super(RMId.INVALID);
            this.href = href;
        }

        @Override
        public Update clone() {
            return new OpenPageInNewTab(this.href);
        }

        @Override
        protected String getAction() {
            return "open page in new tab";
        }

        @Override
        protected void fillJsonObject(final JsonObject obj) {
            obj.addString("href", this.href);
        }
    }
}
