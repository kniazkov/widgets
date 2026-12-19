import { readScript, readScriptGroup, readPageRuntime } from "./helpers/scripts.js";
import { JSDOM } from "jsdom";
import { afterEach, describe, expect, it, vi } from "vitest";

let dom;
afterEach(() => dom?.window.close());

function harness(head = "", push = false, initial = "") {
    dom = new JSDOM(`<!doctype html><head>${head}</head><body>${initial}</body>`, {
        runScripts: "outside-only",
        url: "http://localhost/catalog?filter=blue"
    });
    const win = dom.window;
    const requests = [];
    const intervals = new Map();
    let timer = 0;
    const timeouts = new Map();
    let now = Date.now();
    win.Date.now = () => now;
    const nativeTimeout = win.setTimeout.bind(win);
    win.setTimeout = (callback, delay) => {
        if (!delay) return nativeTimeout(callback);
        // jsdom history uses its own task queue; runtime timers are explicitly driven below.
        timeouts.set(++timer, { callback, due: now + delay });
        return timer;
    };
    win.clearTimeout = id => timeouts.delete(id);
    const tick = () => {
        now += 30000;
        for (const callback of [...intervals.values()]) callback();
        for (const [id, task] of [...timeouts]) {
            if (task.due <= now) {
                timeouts.delete(id);
                task.callback();
            }
        }
    };
    win.scrollTo = (x, y) => {
        win.scrollX = x;
        win.scrollY = y;
    };
    win.requestAnimationFrame = callback => callback();
    win.cancelAnimationFrame = () => {};
    win.setInterval = callback => {
        intervals.set(++timer, callback);
        return timer;
    };
    win.clearInterval = id => intervals.delete(id);
    win.console.log = () => {};
    win.__request = (request, callback) => requests.push({ request, callback });
    win.eval(`${readScript("options.js")}\n${readScriptGroup("shared")}
        sendRequest = window.__request;
        ${
            push
                ? `registerPushChannel = (configuration, client, credentials, wake) => {
            wake();
            return {available: () => true, send: window.__request, dispose() {}};
        };`
                : ""
        }
        isMobileDevice = () => false;
        ${readPageRuntime()}
        ${readScript("navigation.js")}
        initNavigation("session", "/catalog", {filter: "blue"}, ["/catalog", "/product"]);
    `);
    function answer(action, body, client) {
        const item = requests.find(
            item =>
                !item.answered &&
                item.request.action === action &&
                (client === undefined || item.request.client === client)
        );
        expect(item, `pending ${action} for ${client}`).toBeTruthy();
        item.answered = true;
        item.callback(JSON.stringify(typeof body === "function" ? body(item.request) : body));
        return item.request;
    }
    function updates(client, values = [], extra = {}) {
        answer(
            "synchronize",
            request => {
                const base = Number(request.lastUpdate.slice(1));
                return {
                    serverId: "server",
                    channelToken: "test-channel",
                    clientAlive: true,
                    result: true,
                    lastEvent: "#0",
                    updateEpoch: "stream-" + client,
                    updateBase: base,
                    updateThrough: base + values.length,
                    snapshot: base === 0,
                    updates: values.map((update, index) => ({
                        ...update,
                        sequence: base + index + 1
                    })),
                    ...extra
                };
            },
            client
        );
    }
    function created(id, text = id, tabId, publicDocument, tail = []) {
        answer("new instance", {
            id,
            serverId: "server",
            channelToken: "test-channel",
            tabId,
            updateVersion: "2",
            updateCapability: "sequenced-updates",
            updateEpoch: "stream-" + id,
            publicDocument
        });
        updates(id, [
            { id: "#1", action: "create widget", type: "root", widget: "#1" },
            { id: "#2", action: "create widget", type: "text", widget: "#2" },
            { id: "#3", action: "set text", widget: "#2", text },
            { id: "#4", action: "append child", widget: "#2", container: "#1" },
            ...tail
        ]);
    }
    function navigate(href) {
        const link = win.document.createElement("a");
        link.href = href;
        win.document.body.appendChild(link);
        link.click();
        link.remove();
    }
    async function back() {
        await new Promise(resolve => {
            win.addEventListener("popstate", resolve, { once: true });
            win.history.back();
        });
    }
    return { win, requests, intervals, tick, answer, updates, created, navigate, back };
}

describe("page history cache", () => {
    it("uses separate history visits on mounted local links without rebuilding or replaying the page", async () => {
        const h = harness();
        const href = "/catalog?item=7";
        h.created("catalog", "target", undefined, undefined, [
            {
                id: "#5",
                action: "set page link",
                widget: "#2",
                href,
                highlight: true,
                remove: false
            }
        ]);
        const root = h.win.document.querySelector(".widgets-page");
        const target = root.firstElementChild;
        const animate = vi.fn(() => ({ cancel() {} }));
        target.animate = animate;
        target.getClientRects = () => [{}];
        target.scrollIntoView = () => h.win.scrollTo(0, 700);
        h.win.scrollTo(0, 32);
        h.navigate(href);
        expect(h.win.location.search).toBe("?item=7");
        expect(h.win.document.querySelector(".widgets-page")).toBe(root);
        expect(h.win.scrollY).toBe(700);
        expect(animate).toHaveBeenCalledTimes(1);
        await h.back();
        expect(h.win.location.search).toBe("?filter=blue");
        expect(h.win.scrollY).toBe(32);
        await new Promise(resolve => {
            h.win.addEventListener("popstate", resolve, { once: true });
            h.win.history.forward();
        });
        expect(h.win.scrollY).toBe(700);
        expect(h.win.document.querySelector(".widgets-page")).toBe(root);
        expect(animate).toHaveBeenCalledTimes(1);
        expect(h.requests.filter(item => item.request.action === "new instance")).toHaveLength(1);
        // A hidden target uses the real link and the ordinary page flow.
        target.hidden = true;
        h.navigate(href);
        expect(h.requests.filter(item => item.request.action === "new instance")).toHaveLength(2);
    });

    it("revalidates retained push pages on Back while suppressing idle polling", async () => {
        const h = harness("", true);
        h.created("catalog");
        const root = h.win.document.querySelector(".widgets-page");
        const initialRequests = h.requests.length;
        h.tick();
        expect(h.requests).toHaveLength(initialRequests);
        h.navigate("/product");
        h.created("product");
        await h.back();
        expect(root.isConnected).toBe(false);
        h.updates("catalog");
        expect(h.win.document.querySelector(".widgets-page")).toBe(root);
        expect(h.requests.filter(x => x.request.action === "new instance")).toHaveLength(2);
    });

    it("keeps rapid scroll events in memory and persists once before navigation", async () => {
        const h = harness();
        h.created("catalog");
        const replace = vi.spyOn(h.win.history, "replaceState");
        for (let y = 1; y <= 1000; y++) {
            h.win.scrollTo(0, y);
            h.win.dispatchEvent(new h.win.Event("scroll"));
        }
        expect(replace).not.toHaveBeenCalled();
        h.navigate("/product");
        expect(replace).toHaveBeenCalledTimes(1);
        expect(replace.mock.calls[0][0].widgetsPage.y).toBe(1000);
        h.created("product");
        await h.back();
        h.updates("catalog");
        expect(h.win.scrollY).toBe(1000);
    });

    it.each(["SecurityError", "QuotaExceededError"])(
        "keeps cached scroll and navigation usable when scroll persistence throws %s",
        async name => {
            const h = harness();
            h.created("catalog");
            const warning = vi.spyOn(h.win.console, "warn").mockImplementation(() => {});
            vi.spyOn(h.win.history, "replaceState").mockImplementation(() => {
                throw new h.win.DOMException("history write refused", name);
            });
            h.win.scrollTo(0, 850);
            h.navigate("/product");
            h.created("product");
            await h.back();
            h.updates("catalog");
            expect(h.win.scrollY).toBe(850);
            expect(h.win.document.body.textContent).not.toContain("Client Error");
            expect(warning).toHaveBeenCalledTimes(1);
            h.win.scrollTo(0, 920);
            h.win.dispatchEvent(new h.win.Event("pagehide"));
            expect(warning).toHaveBeenCalledTimes(1);
            expect(h.requests.some(x => x.request.action === "kill")).toBe(true);
        }
    );

    it("persists the final scroll position before page teardown", () => {
        const h = harness();
        h.created("catalog");
        h.win.scrollTo(0, 670);
        h.win.dispatchEvent(new h.win.Event("pagehide"));
        expect(h.win.history.state.widgetsPage.y).toBe(670);
    });

    it("returns the same DOM and server instance with its scroll position", async () => {
        const h = harness();
        h.created("catalog");
        const root = h.win.document.querySelector(".widgets-page");
        root.dataset.retained = "yes";
        h.win.scrollTo(0, 850);
        h.navigate("/product?id=42");
        expect(h.requests.at(-1).request).toMatchObject({
            action: "new instance",
            address: "/product",
            id: "42"
        });
        h.created("product");
        expect(root.isConnected).toBe(false);
        await h.back();
        expect(root.isConnected).toBe(false);
        h.updates("catalog");
        expect(h.win.document.querySelector(".widgets-page")).toBe(root);
        expect(h.win.scrollY).toBe(850);
        expect(h.requests.filter(x => x.request.action === "new instance")).toHaveLength(2);
        expect(h.requests.filter(x => x.request.action === "kill")).toHaveLength(0);
    });

    it("applies delayed replies to the hidden runtime and separates repeat visits", async () => {
        const h = harness();
        h.created("first");
        const root = h.win.document.querySelector(".widgets-page");
        h.tick();
        h.navigate("/catalog?filter=blue");
        h.created("second");
        h.updates("first", [{ id: "#5", action: "set text", widget: "#2", text: "late" }]);
        expect(root.textContent).toBe("late");
        expect(h.win.document.body.textContent).toBe("second");
        await h.back();
        h.updates("first");
        expect(h.win.document.body.textContent).toBe("late");
    });

    it("bounds inactive pages and recreates an evicted history entry", async () => {
        const h = harness();
        h.created("first");
        for (let i = 0; i < 4; i++) {
            h.navigate(`/product?id=${i}`);
            h.created(`product${i}`);
        }
        expect(
            h.requests.filter(x => x.request.action === "kill").map(x => x.request.client)
        ).toEqual(["first"]);
        for (let i = 2; i >= 0; i--) {
            await h.back();
            h.updates(`product${i}`);
        }
        await h.back();
        expect(
            h.requests.filter(item => item.request.action === "new instance").at(-1).request
        ).toMatchObject({
            action: "new instance",
            address: "/catalog",
            filter: "blue"
        });
    });

    it("expires hidden pages by age even when no navigation happens", () => {
        const h = harness();
        h.created("first");
        h.navigate("/product");
        h.created("second");
        const now = h.win.Date.now();
        h.win.Date.now = () => now + 120001;
        h.tick();
        expect(
            h.requests.some(x => x.request.action === "kill" && x.request.client === "first")
        ).toBe(true);
    });

    it("rebuilds a dead cached instance before displaying it", async () => {
        const h = harness();
        h.created("first");
        h.navigate("/product");
        h.created("second");
        await h.back();
        h.updates("first", [], { clientAlive: false });
        expect(h.win.document.body.textContent).toBe("");
        expect(
            h.requests.filter(item => item.request.action === "new instance").at(-1).request
        ).toMatchObject({
            action: "new instance",
            address: "/catalog",
            filter: "blue"
        });
        h.created("replacement");
        expect(h.win.document.body.textContent).toBe("replacement");
    });

    it("invalidates hidden pages on authentication change and ignores late creation", () => {
        const h = harness();
        h.navigate("/product");
        h.created("pending-catalog");
        h.created("product");
        h.tick();
        h.updates("product", [{ id: "#5", action: "clear page cache" }]);
        expect(
            h.requests.some(
                x => x.request.action === "kill" && x.request.client === "pending-catalog"
            )
        ).toBe(true);
        expect(h.win.localStorage.getItem("widgetsPageCacheInvalidation")).toBeTruthy();
    });
    it("kills a late-created client after its entry was evicted", () => {
        const h = harness();
        for (let i = 0; i < 4; i++) {
            h.navigate(`/product?id=${i}`);
        }
        h.answer("new instance", {
            id: "late-client",
            serverId: "server",
            channelToken: "test-channel"
        });
        expect(
            h.requests.some(x => x.request.action === "kill" && x.request.client === "late-client")
        ).toBe(true);
        expect(
            h.requests.some(
                x => x.request.action === "synchronize" && x.request.client === "late-client"
            )
        ).toBe(false);
    });

    it("rebuilds active and cached pages after another tab changes authentication", () => {
        const h = harness();
        h.created("first");
        h.navigate("/product");
        h.created("second");
        h.win.dispatchEvent(
            new h.win.StorageEvent("storage", {
                key: "widgetsPageCacheInvalidation",
                newValue: "other-tab"
            })
        );
        expect(
            h.requests.filter(x => x.request.action === "kill").map(x => x.request.client)
        ).toEqual(["first", "second"]);
        expect(h.requests.at(-1).request).toMatchObject({
            action: "new instance",
            address: "/product"
        });
        expect(h.win.document.body.textContent).toBe("");
    });
});

describe("page metadata", () => {
    const change = (id, name, value) => ({
        id: "#" + id,
        action: "set document " + name,
        widget: "#1",
        ["document " + name]: value
    });
    const tick = h => {
        h.tick();
    };

    it("restores defaults, retains hidden updates and restores metadata on Back/Forward", async () => {
        const h = harness('<title>Shop</title><meta name="description" content="Site">');
        h.created("first");
        tick(h);
        h.updates("first", [
            change(5, "title", "Product"),
            change(6, "description", "Details"),
            change(7, "robots", "noindex")
        ]);
        expect(h.win.document.title).toBe("Product");
        expect(h.win.document.querySelector('meta[name="robots"]').content).toBe("noindex");
        tick(h);
        h.navigate("/product");
        expect(h.win.document.title).toBe("Shop");
        expect(h.win.document.querySelector('meta[name="robots"]')).toBeNull();
        h.created("second");
        h.updates("first", [change(8, "title", "Updated while hidden")]);
        expect(h.win.document.title).toBe("Shop");
        await h.back();
        h.updates("first");
        expect(h.win.document.title).toBe("Updated while hidden");
        expect(h.win.document.querySelector('meta[name="description"]').content).toBe("Details");
        await new Promise(resolve => {
            h.win.addEventListener("popstate", resolve, { once: true });
            h.win.history.forward();
        });
        h.updates("second");
        expect(h.win.document.title).toBe("Shop");
        expect(h.win.document.querySelector('meta[name="description"]').content).toBe("Site");
    });

    it("uses text safely, removes empty overrides and does not duplicate head elements", () => {
        const h = harness('<title>Shop</title><meta name="description" content="Site">');
        h.created("first");
        const unsafe = '</title><script>bad()</script>"&';
        tick(h);
        h.updates("first", [change(5, "title", unsafe), change(6, "description", unsafe)]);
        expect(h.win.document.title).toBe(unsafe);
        expect(h.win.document.querySelector('meta[name="description"]').content).toBe(unsafe);
        expect(h.win.document.head.querySelector("script")).toBeNull();
        tick(h);
        h.updates("first", [change(7, "title", "New"), change(8, "description", "")]);
        expect(h.win.document.head.querySelectorAll("title")).toHaveLength(1);
        expect(h.win.document.querySelector('meta[name="description"]')).toBeNull();
    });
});

describe("cached page interaction styles", () => {
    it.each(["link", "button", "active text", "inline block", "active image"])(
        "clears hover, press and focus on %s across repeated Back navigation",
        async type => {
            const h = harness();
            h.created("catalog");
            // Use the real runtime's registry and protocol to create both navigation targets.
            h.tick();
            const commands = [];
            for (const widget of ["#10", "#11"]) {
                commands.push(
                    { action: "create widget", type, widget },
                    { action: "append child", widget, container: "#1" }
                );
            }
            h.updates(
                "catalog",
                commands.map((command, index) => ({
                    ...command,
                    id: "#" + (index + 5)
                }))
            );
            const root = h.win.document.querySelector(".widgets-page");
            const targets = [...root.children].slice(-2);
            for (const [index, target] of targets.entries()) {
                target._properties.normal.color = "black";
                target._properties.hovered.color = "red";
                target._properties.active.color = "blue";
                target._properties.focused.color = "green";
                target.dispatchEvent(new h.win.MouseEvent("pointerenter"));
                expect(target.style.color).toBe("red");
                target.dispatchEvent(new h.win.MouseEvent("pointerdown"));
                expect(target._states.active).toBe(true);
                target._states.focused = true;
                h.navigate("/product?id=" + index);
                h.created("product" + index);
                await h.back();
                h.updates("catalog");
                expect(root.isConnected).toBe(true);
                for (const restored of targets.slice(0, index + 1)) {
                    expect(restored._states.hovered).toBe(false);
                    expect(restored._states.active).toBe(false);
                    expect(restored._states.focused).toBe(false);
                    expect(restored.style.color).toBe("black");
                }
                target.dispatchEvent(new h.win.MouseEvent("pointerenter"));
                expect(target.style.color).toBe("red");
                target.dispatchEvent(new h.win.MouseEvent("pointerleave"));
                expect(target.style.color).toBe("black");
            }
        }
    );
});

describe("document tab context", () => {
    it("shares a server token across navigation without trusting URL parameters", async () => {
        const h = harness();
        expect(h.requests[0].request.tabId).toBeUndefined();
        h.created("catalog", "catalog", "tab-one");
        h.navigate("/product?tabId=untrusted");
        const request = h.requests.find(
            item => !item.answered && item.request.action === "new instance"
        );
        expect(request.request.tabId).toBe("tab-one");
        h.created("product", "product", "tab-one");
        await h.back();
        h.updates("catalog");
        expect(h.win.document.body.textContent).toContain("catalog");
        expect(h.win.location.href).not.toContain("tab-one");
        expect(JSON.stringify(h.win.history.state)).not.toContain("tab-one");
        expect(h.win.localStorage.getItem("tabId")).toBeNull();
        expect(h.win.sessionStorage.length).toBe(0);
    });

    it.each([{ tabContextExpired: true }, { serverId: "new-server" }])(
        "discards all retained pages and the context on %j",
        async invalid => {
            const h = harness();
            h.created("catalog", "old operator page", "tab-one");
            h.navigate("/product");
            h.created("product", "operator", "tab-one");
            h.tick();
            h.updates("product", [], invalid);
            const fresh = h.requests
                .filter(item => !item.answered && item.request.action === "new instance")
                .at(-1);
            expect(fresh.request.tabId).toBeUndefined();
            h.created("fresh", "normal", "tab-two");
            await h.back();
            const back = h.requests
                .filter(item => !item.answered && item.request.action === "new instance")
                .at(-1);
            expect(back.request.tabId).toBe("tab-two");
            expect(h.win.document.body.textContent).not.toContain("old operator page");
        }
    );

    it("keeps the tab when only a page Client expires", () => {
        const h = harness();
        h.created("catalog", "catalog", "tab-one");
        h.tick();
        h.updates("catalog", [], { clientAlive: false });
        const request = h.requests
            .filter(item => !item.answered && item.request.action === "new instance")
            .at(-1);
        expect(request.request.tabId).toBe("tab-one");
    });

    it("recovers an invalid creation token without retaining cached pages", () => {
        const h = harness();
        h.created("catalog", "catalog", "tab-one");
        h.navigate("/product");
        h.answer("new instance", {
            tabContextExpired: true,
            serverId: "server",
            channelToken: "test-channel",
            result: false
        });
        const request = h.requests
            .filter(item => !item.answered && item.request.action === "new instance")
            .at(-1);
        expect(request.request.tabId).toBeUndefined();
        h.created("fresh", "normal", "tab-two");
        expect(h.win.document.body.textContent).toContain("normal");
    });
});

describe("public bootstrap replacement", () => {
    it("keeps initial content until the tree is ready and replaces it once", () => {
        const h = harness(
            "<title>Public</title>",
            false,
            '<div id="widgets-initial" class="widgets-page"><article class="widgets-public"><h1>Public</h1></article></div>'
        );
        expect(h.win.document.querySelector("#widgets-initial")).not.toBeNull();
        h.created("#10", "Live controls", undefined, {
            title: "Public",
            description: "Description",
            canonical: "https://example.com/catalog",
            image: "",
            blocks: [{ tag: "h1", text: "Public" }]
        });
        expect(h.win.document.querySelector("#widgets-initial")).toBeNull();
        expect(h.win.document.querySelectorAll(".widgets-public")).toHaveLength(1);
        expect(h.win.document.body.textContent).toBe("PublicLive controls");
        expect(h.win.document.querySelector('link[rel="canonical"]').href).toBe(
            "https://example.com/catalog"
        );
        h.tick();
        h.updates("#10");
        expect(h.win.document.querySelectorAll(".widgets-public")).toHaveLength(1);
    });
});

describe("one-time page scroll", () => {
    const scroll = { id: "#5", action: "scroll page to widget", widget: "#2", highlight: false };

    function useScrollSpy(h) {
        const calls = [];
        h.win.Element.prototype.getClientRects = () => [{}];
        h.win.Element.prototype.scrollIntoView = function () {
            calls.push(this.textContent);
            h.win.scrollTo(0, 600);
        };
        return calls;
    }

    it("waits for the final batch and ignores its replay and removed targets", () => {
        const h = harness();
        const calls = useScrollSpy(h);
        h.created("catalog");
        h.tick();
        h.updates("catalog", [scroll], { moreUpdates: true });
        expect(calls).toEqual([]);
        h.updates("catalog");
        expect(calls).toEqual(["catalog"]);

        h.win.scrollTo(0, 350);
        h.tick();
        h.updates("catalog", [], {
            updateBase: 4,
            updateThrough: 5,
            snapshot: false,
            updates: [{ ...scroll, sequence: 5 }]
        });
        expect(calls).toEqual(["catalog"]);
        expect(h.win.scrollY).toBe(350);

        h.tick();
        h.updates("catalog", [
            scroll,
            { id: "#6", action: "remove child", widget: "#2", container: "#1" }
        ]);
        expect(calls).toEqual(["catalog"]);
    });

    it("does not re-run an initial command when Back finds an expired server instance", async () => {
        const h = harness();
        const calls = useScrollSpy(h);
        h.created("catalog", "catalog", undefined, undefined, [scroll]);
        expect(calls).toEqual(["catalog"]);
        h.win.scrollTo(0, 360);
        h.navigate("/product");
        h.created("product");
        await h.back();

        h.updates("catalog", [], { clientAlive: false });
        h.created("rebuilt", "catalog after expiry", undefined, undefined, [scroll]);
        expect(h.win.document.body.textContent).toContain("catalog after expiry");
        expect(h.win.scrollY).toBe(360);
        expect(calls).toEqual(["catalog"]);
    });

    it("drops a command for a hidden page and preserves scroll when Back rebuilds it", async () => {
        const h = harness();
        const calls = useScrollSpy(h);
        h.created("catalog");
        h.win.scrollTo(0, 370);
        h.tick();
        h.navigate("/product");
        h.created("product");
        h.updates("catalog", [scroll]);
        expect(calls).toEqual([]);

        h.tick();
        h.updates("product", [{ id: "#5", action: "clear page cache" }]);
        await h.back();
        h.created("rebuilt", "restored catalog", undefined, undefined, [scroll]);
        expect(h.win.document.body.textContent).toContain("restored catalog");
        expect(h.win.scrollY).toBe(370);
        expect(calls).toEqual([]);
    });
});
