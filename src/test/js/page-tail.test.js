import { JSDOM } from "jsdom";
import { afterEach, expect, it, vi } from "vitest";
import { readScript } from "./helpers/scripts.js";

let dom;
afterEach(() => dom?.window.close());

function harness() {
    dom = new JSDOM('<main><div id="thread"></div><textarea></textarea></main>', {
        pretendToBeVisual: true,
        runScripts: "outside-only"
    });
    const win = dom.window;
    const root = win.document.querySelector("main");
    const panel = win.document.querySelector("#thread");
    panel._widgetType = "panel";
    panel.getClientRects = () => [{}];
    let height = 1000;
    let y = 500;
    let active = true;
    const frames = new Map();
    const observers = [];
    let frameId = 0;
    Object.defineProperty(win.document.documentElement, "scrollHeight", { get: () => height });
    Object.defineProperty(win, "innerHeight", { value: 500 });
    Object.defineProperty(win, "scrollY", { get: () => y });
    win.scrollTo = vi.fn(({ top }) => (y = top - 500));
    win.requestAnimationFrame = run => {
        frames.set(++frameId, run);
        return frameId;
    };
    win.cancelAnimationFrame = id => frames.delete(id);
    win.ResizeObserver = class {
        constructor(callback) {
            observers.push(this);
            this.notify = callback;
            this.observe = vi.fn();
            this.disconnect = vi.fn();
        }
    };
    const cleanup = vi.spyOn(win, "removeEventListener");
    const build = win.eval(`(root, panel, isActive) => {
        const widgets = {"#1":panel};
        const pageContext = {root, canFollowTail:isActive,beforeScroll() {}};
        const validUpdateWidgetId = value => value === "#1";
        ${readScript("client/page-tail.js")}
        return {setPageTailFollowing,beforePageTailAppend,flushPageTail,cancelPageTail};
    }`);
    const api = build(root, panel, () => active);
    return {
        win,
        panel,
        api,
        cleanup,
        observers,
        enable: () => api.setPageTailFollowing({ widget: "#1", enabled: true }),
        grow: () => {
            height += 100;
        },
        hide: () => {
            active = false;
        },
        flushFrame: () => {
            const queued = [...frames.values()];
            frames.clear();
            queued.forEach(callback => callback());
        },
        scrollUp: () => {
            y -= 75;
            win.dispatchEvent(new win.WheelEvent("wheel", { deltaY: -75 }));
        }
    };
}

it("snapshots before the first append and waits for the terminal batch", () => {
    const h = harness();
    expect(h.enable()).toBe(true);
    h.api.beforePageTailAppend(h.panel);
    h.grow();
    h.api.beforePageTailAppend(h.panel);
    h.grow();
    h.flushFrame();
    expect(h.win.scrollTo).not.toHaveBeenCalled();
    h.api.flushPageTail(true);
    h.flushFrame();
    expect(h.win.scrollTo).toHaveBeenCalledOnce();
    expect(h.win.scrollTo).toHaveBeenCalledWith({ left: 0, top: 1200, behavior: "instant" });
    h.grow();
    h.observers[0].notify();
    h.flushFrame();
    expect(h.win.scrollTo).toHaveBeenLastCalledWith({
        left: 0,
        top: 1300,
        behavior: "instant"
    });
});

it("cancels the observer and user handlers after scrolling away or leaving the page", () => {
    const h = harness();
    h.enable();
    h.api.beforePageTailAppend(h.panel);
    h.grow();
    h.api.flushPageTail(true);
    h.flushFrame();
    h.scrollUp();
    expect(h.observers[0].disconnect).toHaveBeenCalledOnce();
    expect(h.cleanup.mock.calls.map(([event]) => event)).toEqual([
        "wheel",
        "touchmove",
        "keydown",
        "scroll"
    ]);
    h.grow();
    h.observers[0].notify();
    h.api.beforePageTailAppend(h.panel);
    h.api.flushPageTail(true);
    h.flushFrame();
    expect(h.win.scrollTo).toHaveBeenCalledOnce();

    h.hide();
    h.api.beforePageTailAppend(h.panel);
    h.api.flushPageTail(true);
    h.flushFrame();
    expect(h.win.scrollTo).toHaveBeenCalledOnce();
});

it("does not scroll by default or after an explicit scroll has cancelled the pending work", () => {
    const h = harness();
    h.api.beforePageTailAppend(h.panel);
    h.api.flushPageTail(true);
    h.flushFrame();
    expect(h.win.scrollTo).not.toHaveBeenCalled();
    h.enable();
    h.api.beforePageTailAppend(h.panel);
    h.grow();
    h.api.cancelPageTail();
    h.api.flushPageTail(true);
    h.flushFrame();
    expect(h.win.scrollTo).not.toHaveBeenCalled();
});
