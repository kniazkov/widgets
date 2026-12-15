/*
 * Copyright (c) 2026 Ivan Kniazkov
 */

const pageTailThreshold = 24;
let pageTailPanel = null;
let pageTailPending = false;
let pageTailFollowing = false;
let pageTailFrame = null;
let pageTailObserver = null;
let pageTailLastY = null;
let pageTailRemoveListeners = null;

function setPageTailFollowing(update) {
    if (!validUpdateWidgetId(update.widget) || typeof update.enabled !== "boolean") return false;
    const target = widgets[update.widget];
    if (target?._widgetType !== "panel") return false;
    if (!update.enabled && pageTailPanel !== target) return true;
    if (update.enabled && pageTailPanel === target) return true;
    cancelPageTail();
    pageTailPanel = update.enabled ? target : null;
    return true;
}

function pageTailIsVisible() {
    return (
        pageContext?.canFollowTail?.() &&
        !document.hidden &&
        pageTailPanel?.isConnected &&
        pageContext.root.contains(pageTailPanel) &&
        !pageTailPanel.closest("[hidden], [inert]") &&
        pageTailPanel.getClientRects().length > 0
    );
}

function distanceFromPageBottom() {
    const scroller = document.scrollingElement || document.documentElement;
    return Math.max(0, scroller.scrollHeight - window.innerHeight - window.scrollY);
}

function beforePageTailAppend(panel) {
    if (panel !== pageTailPanel || !pageTailIsVisible() || pageTailPending) return;
    if (!pageTailFollowing && distanceFromPageBottom() > pageTailThreshold) return;
    // Sample before the first append; split receipts can have further inserts before their commit.
    pageTailPending = true;
    listenForPageTailInterruption();
}

function flushPageTail(allowed) {
    if (!pageTailPending) {
        if (pageTailFollowing && !pageTailIsVisible()) cancelPageTail();
        return;
    }
    pageTailPending = false;
    if (!allowed || !pageTailIsVisible()) {
        cancelPageTail();
        return;
    }
    pageTailFollowing = true;
    if (!pageTailObserver && typeof ResizeObserver === "function") {
        // The root includes the reply form and observes late changes outside the panel too.
        pageTailObserver = new ResizeObserver(schedulePageTail);
        pageTailObserver.observe(pageContext.root);
    }
    schedulePageTail();
}

function schedulePageTail() {
    if (!pageTailFollowing || pageTailPending || pageTailFrame !== null) return;
    pageTailFrame = window.requestAnimationFrame(() => {
        pageTailFrame = null;
        if (!pageTailIsVisible()) {
            cancelPageTail();
            return;
        }
        if (distanceFromPageBottom() > 0) {
            pageContext.beforeScroll();
            const scroller = document.scrollingElement || document.documentElement;
            window.scrollTo({
                left: window.scrollX,
                top: scroller.scrollHeight,
                behavior: "instant"
            });
        }
        pageTailLastY = window.scrollY;
    });
}

function listenForPageTailInterruption() {
    if (pageTailRemoveListeners) return;
    const wheel = event => {
        if (event.deltaY < 0 && !event.ctrlKey) cancelPageTail();
    };
    const keydown = event => {
        if (event.target.closest?.("input, textarea, select, [contenteditable]")) return;
        if (
            ["ArrowUp", "PageUp", "Home"].includes(event.key) ||
            (event.key === " " && event.shiftKey)
        )
            cancelPageTail();
    };
    const scroll = () => {
        // Also detect a dragged scrollbar. Ignore clamping at the new bottom after content shrinks.
        if (
            pageTailLastY !== null &&
            window.scrollY < pageTailLastY - 2 &&
            distanceFromPageBottom() > pageTailThreshold
        )
            cancelPageTail();
    };
    const visibility = () => {
        if (document.hidden) cancelPageTail();
    };
    window.addEventListener("wheel", wheel, { passive: true });
    window.addEventListener("touchmove", cancelPageTail, { passive: true });
    window.addEventListener("keydown", keydown);
    window.addEventListener("scroll", scroll, { passive: true });
    document.addEventListener("visibilitychange", visibility);
    pageTailRemoveListeners = () => {
        window.removeEventListener("wheel", wheel);
        window.removeEventListener("touchmove", cancelPageTail);
        window.removeEventListener("keydown", keydown);
        window.removeEventListener("scroll", scroll);
        document.removeEventListener("visibilitychange", visibility);
    };
}

function cancelPageTail() {
    if (pageTailFrame !== null) window.cancelAnimationFrame(pageTailFrame);
    pageTailFrame = null;
    pageTailPending = false;
    pageTailFollowing = false;
    pageTailLastY = null;
    pageTailObserver?.disconnect();
    pageTailObserver = null;
    pageTailRemoveListeners?.();
    pageTailRemoveListeners = null;
}
