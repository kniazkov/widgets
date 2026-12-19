/*
 * Copyright (c) 2026 Ivan Kniazkov
 */

// History entries own independent runtimes, including detached DOM and protocol checkpoints.
function initNavigation(sessionId, address, data, addresses = [address], siteMetadata = null) {
    const defaults = siteMetadata || readDocumentMetadata();
    let initial = document.getElementById("widgets-initial");
    const initialUrl = window.location.href;
    const pages = new Map();
    // Deliberately memory-only: reloads and duplicated sessionStorage cannot inherit a mode.
    const tab = { id: null };
    const routes = new Set(addresses);
    const stateKey = "widgetsPage";
    const invalidationKey = "widgetsPageCacheInvalidation";
    let active = null;
    // A local link adds a history visit, not another page runtime.
    const visitScroll = new Map();
    const pageId = state => state.pageId || state.id;
    function rememberVisit(state) {
        visitScroll.delete(state.id);
        visitScroll.set(state.id, { x: state.x, y: state.y });
        if (visitScroll.size > 256) visitScroll.delete(visitScroll.keys().next().value);
    }
    let serial = 0;
    let accessOrder = 0;
    let scrollPersistenceWarning = false;
    let epoch = localStorage.getItem(invalidationKey);
    window.history.scrollRestoration = "manual";

    function newState() {
        return { id: sessionId + ":" + ++serial, x: 0, y: 0 };
    }

    function saveScroll() {
        if (!active || active.restoring) {
            return;
        }
        active.state.x = window.scrollX;
        active.state.y = window.scrollY;
        rememberVisit(active.state);
    }

    // Scrolling only updates memory: frequent History API writes can be rejected by Safari.
    function persistScroll() {
        saveScroll();
        if (!active || window.history.state?.[stateKey]?.id !== active.state.id) {
            return;
        }
        try {
            window.history.replaceState(
                { ...window.history.state, [stateKey]: { ...active.state } },
                ""
            );
        } catch (error) {
            if (error.name !== "SecurityError" && error.name !== "QuotaExceededError") {
                throw error;
            }
            // Cached entries still retain exact coordinates when optional persistence is refused.
            if (!scrollPersistenceWarning) {
                scrollPersistenceWarning = true;
                console.warn("Widgets scroll history persistence unavailable", error.name);
            }
        }
    }

    function dispose(entry) {
        pages.delete(pageId(entry.state));
        entry.runtime.disposeClient();
        entry.root.remove();
        entry.error?.remove();
    }

    function prune() {
        const hidden = [...pages.values()].filter(entry => entry !== active);
        hidden.sort((a, b) => b.hiddenOrder - a.hiddenOrder);
        hidden.forEach((entry, index) => {
            if (index >= PAGE_CACHE_SIZE || Date.now() - entry.hiddenAt >= PAGE_CACHE_TTL) {
                dispose(entry);
            }
        });
    }

    // Expire hidden entries even when the active page remains open indefinitely.
    window.setInterval(prune, Math.min(PAGE_CACHE_TTL, 15_000));

    function clearCache(broadcast = true) {
        for (const entry of pages.values()) {
            if (entry !== active) {
                dispose(entry);
            }
        }
        if (broadcast) {
            epoch = sessionId + ":" + ++serial;
            localStorage.setItem(invalidationKey, epoch);
        }
    }

    function resetTab() {
        tab.id = null;
        const current = active;
        for (const entry of [...pages.values()]) {
            dispose(entry);
        }
        active = null;
        if (current) {
            rebuild(current);
        }
    }

    function rebuild(entry) {
        // A new server instance for an existing history entry is not a new navigation.
        activate(entry.state, entry.url, undefined, entry.shown || entry.restoringHistory);
    }

    function restoreScroll(entry) {
        if (active !== entry || !entry.root.isConnected) {
            return;
        }
        window.scrollTo(entry.state.x, entry.state.y);
        if (
            (window.scrollX === entry.state.x && window.scrollY === entry.state.y) ||
            Date.now() >= entry.scrollDeadline
        ) {
            entry.restoring = false;
        }
    }

    function showMetadata(entry) {
        if (active === entry && (!initial || !entry.waiting)) {
            applyDocumentMetadata({
                ...defaults,
                ...entry.publicMetadata,
                ...entry.root._documentMetadata
            });
        }
    }

    function show(entry) {
        if (active === entry) {
            document.body.style.backgroundColor = entry.root.style.backgroundColor;
        }
        if (active !== entry || !entry.waiting) {
            return;
        }
        entry.waiting = false;
        entry.shown = true;
        showMetadata(entry);
        entry.error?.remove();
        if (initial) {
            const scroll = { x: window.scrollX, y: window.scrollY };
            initial.replaceWith(entry.root);
            initial = null;
            if (entry.url === initialUrl) Object.assign(entry.state, scroll);
        } else {
            document.body.appendChild(entry.root);
        }
        entry.runtime.refreshCountdowns?.();
        entry.runtime.refreshModalStack?.();
        entry.restoring = true;
        entry.scrollDeadline = Date.now() + 2000;
        restoreScroll(entry);
        entry.scrollFrame = window.requestAnimationFrame(() => {
            entry.scrollFrame = null;
            restoreScroll(entry);
        });
    }

    function activate(state, url, initialData, restoringHistory = false) {
        saveScroll();
        if (restoringHistory) state = { ...state, ...visitScroll.get(state.id) };
        if (initial && url !== initialUrl) {
            initial.remove();
            initial = null;
        }
        if (!initial) applyDocumentMetadata(defaults);
        if (active) {
            active.hiddenAt = Date.now();
            active.hiddenOrder = ++accessOrder;
            window.cancelAnimationFrame(active.scrollFrame);
            active.runtime.cancelPageScroll();
            active.root.remove();
            active.runtime.refreshCountdowns?.();
            active.runtime.refreshModalStack?.();
            active.runtime.resetInteractionState();
            active.error?.remove();
        }
        prune();
        let entry = pages.get(pageId(state));
        if (!entry) {
            entry = {
                state,
                url,
                root: document.createElement("div"),
                hiddenAt: 0,
                waiting: true,
                restoring: true,
                restoringHistory
            };
            entry.root.className = "widgets-page";
            entry.root.addEventListener(
                "load",
                () => {
                    if (entry.restoring && Date.now() < entry.scrollDeadline) {
                        restoreScroll(entry);
                    }
                },
                true
            );
            entry.runtime = createPageRuntime({
                root: entry.root,
                tab,
                isActive: () => active === entry,
                canFollowTail: () =>
                    active === entry && entry.shown && !entry.waiting && !entry.restoring,
                resetTab,
                metadataChanged: () => showMetadata(entry),
                publicDocument: value => {
                    entry.publicMetadata = publicDocumentMetadata(value);
                    entry.root.prepend(renderPublicDocument(value));
                },
                failure: overlay => {
                    if (entry.waiting && active === entry) {
                        entry.error?.remove();
                        entry.error = overlay.cloneNode(true);
                        document.body.appendChild(entry.error);
                    }
                },
                recovered: () => entry.error?.remove(),
                ready: () => {
                    const allowScroll = !entry.waiting || !entry.restoringHistory;
                    show(entry);
                    return allowScroll;
                },
                beforeScroll: () => {
                    // Explicit scroll wins over both the next animation frame and late media.
                    window.cancelAnimationFrame(entry.scrollFrame);
                    entry.restoring = false;
                },
                expire: () => {
                    dispose(entry);
                    if (active === entry) {
                        active = null;
                        rebuild(entry);
                    }
                },
                clearCache: () => {
                    clearCache();
                    if (active !== entry && active) {
                        const current = active;
                        dispose(current);
                        active = null;
                        rebuild(current);
                    }
                },
                navigate: (href, replace = false) => {
                    if (active === entry) {
                        navigate(href, replace);
                    }
                }
            });
            pages.set(pageId(state), entry);
            active = entry;
            const parameters = initialData || Object.fromEntries(new URL(url).searchParams);
            entry.runtime.initClient(sessionId, new URL(url).pathname, parameters);
        } else {
            active = entry;
            entry.state = state;
            entry.url = url;
            entry.waiting = true;
            entry.restoring = true;
            entry.restoringHistory = true;
            // Verify the retained server instance before exposing its DOM again.
            entry.runtime.mainCycle(true);
        }
        prune();
    }

    function navigate(href, replace = false) {
        const url = new URL(href, window.location.href);
        if (url.origin !== window.location.origin || !routes.has(url.pathname) || url.hash) {
            if (replace) window.location.replace(url.href);
            else window.location.href = url.href;
            return;
        }
        persistScroll();
        const state = newState();
        if (replace) {
            window.history.replaceState({ [stateKey]: { ...state } }, "", url.href);
            if (active) dispose(active);
            active = null;
        } else {
            window.history.pushState({ [stateKey]: { ...state } }, "", url.href);
        }
        activate(state, url.href);
    }

    window.addEventListener("popstate", event => {
        const state = event.state?.[stateKey];
        if (!state) {
            window.location.reload();
            return;
        }
        if (active?.shown && !active.waiting && pageId(active.state) === pageId(state)) {
            saveScroll();
            active.runtime.cancelPageScroll();
            active.state = { ...state, ...visitScroll.get(state.id) };
            active.url = window.location.href;
            active.restoring = true;
            active.scrollDeadline = Date.now() + 2000;
            restoreScroll(active);
            return;
        }
        activate(state, window.location.href, undefined, true);
    });
    window.addEventListener("scroll", saveScroll, { passive: true });
    for (const type of ["wheel", "touchstart", "pointerdown", "keydown"]) {
        window.addEventListener(
            type,
            () => {
                if (active && !active.waiting) {
                    active.restoring = false;
                }
            },
            { passive: true }
        );
    }
    document.addEventListener("click", event => {
        const link = event.target.closest?.("a[href]");
        if (
            !link ||
            event.defaultPrevented ||
            event.button !== 0 ||
            event.ctrlKey ||
            event.metaKey ||
            event.shiftKey ||
            event.altKey ||
            link.hasAttribute("download") ||
            (link.target && link.target !== "_self")
        ) {
            return;
        }
        const url = new URL(link.href);
        if (url.origin === window.location.origin && routes.has(url.pathname) && !url.hash) {
            event.preventDefault();
            if (
                active?.shown &&
                !active.waiting &&
                url.pathname === new URL(active.url).pathname &&
                active.runtime.followPageLink?.(url.pathname + url.search, () => {
                    persistScroll();
                    const state = { ...newState(), pageId: pageId(active.state) };
                    window.history.pushState({ [stateKey]: { ...state } }, "", url.href);
                    active.state = state;
                    active.url = url.href;
                })
            )
                return;
            navigate(url.href);
        }
    });
    window.addEventListener("storage", event => {
        if (event.key === invalidationKey && event.newValue !== epoch) {
            epoch = event.newValue;
            clearCache(false);
            if (active) {
                const entry = active;
                dispose(entry);
                active = null;
                rebuild(entry);
            }
        }
    });
    window.addEventListener("pagehide", () => {
        persistScroll();
        for (const entry of pages.values()) {
            dispose(entry);
        }
    });
    window.addEventListener("pageshow", event => {
        if (event.persisted) {
            // pagehide disposed these runtimes. A restored document starts without its old mode.
            window.location.reload();
        }
    });
    window.addEventListener("error", event => active?.runtime.showClientError(event.error));
    window.addEventListener("unhandledrejection", event =>
        active?.runtime.showClientError(event.reason)
    );
    setInterval(prune, 1000);
    const state = window.history.state?.[stateKey] || newState();
    window.history.replaceState({ ...window.history.state, [stateKey]: { ...state } }, "");
    activate(state, window.location.href, data);
}
