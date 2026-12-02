import { JSDOM } from "jsdom";
import { afterEach, describe, expect, it, vi } from "vitest";
import { readScript } from "./helpers/scripts.js";

let dom;
afterEach(() => dom?.window.close());

function harness(state = "running") {
    dom?.window.close();
    dom = new JSDOM("<!doctype html><body></body>", { runScripts: "outside-only" });
    const contexts = [];
    class AudioContext {
        constructor() {
            this.state = state;
            this.currentTime = 10;
            this.destination = {};
            this.oscillators = [];
            this.gains = [];
            this.resume = vi.fn(() => {
                this.state = "running";
                return Promise.resolve();
            });
            this.close = vi.fn(() => {
                this.state = "closed";
                return Promise.resolve();
            });
            contexts.push(this);
        }
        createOscillator() {
            const node = {
                frequency: { setValueAtTime: vi.fn() },
                connect: vi.fn(),
                disconnect: vi.fn(),
                start: vi.fn(),
                stop: vi.fn()
            };
            this.oscillators.push(node);
            return node;
        }
        createGain() {
            const node = {
                gain: { setValueAtTime: vi.fn(), linearRampToValueAtTime: vi.fn() },
                connect: vi.fn(),
                disconnect: vi.fn()
            };
            this.gains.push(node);
            return node;
        }
    }
    dom.window.AudioContext = AudioContext;
    dom.window.eval(`
        let clientDisposed = false, clientFailed = false;
        let active = true;
        const pageContext = { isActive: () => active };
        ${readScript("client/audio.js")}
        window.audio = { playBeep, unlockBeep, disposeBeep,
            hide: () => { active = false; }, fail: () => { clientFailed = true; } };
    `);
    return { ...dom.window.audio, contexts, window: dom.window };
}

const tone = { frequency: 880, duration: 120, volume: 0.15 };

describe("browser beep", () => {
    it("synthesizes a bounded sine tone with ramps and releases both nodes", () => {
        const h = harness();
        expect(h.playBeep(tone)).toBe(true);
        const c = h.contexts[0],
            oscillator = c.oscillators[0],
            gain = c.gains[0];
        expect(oscillator.type).toBe("sine");
        expect(oscillator.frequency.setValueAtTime).toHaveBeenCalledWith(880, 10);
        expect(oscillator.start).toHaveBeenCalledWith(10);
        expect(oscillator.stop).toHaveBeenCalledWith(10.12);
        expect(gain.gain.linearRampToValueAtTime).toHaveBeenCalledWith(0.15, 10.005);
        expect(gain.gain.linearRampToValueAtTime).toHaveBeenCalledWith(0, 10.12);
        oscillator.onended();
        expect(oscillator.disconnect).toHaveBeenCalledOnce();
        expect(gain.disconnect).toHaveBeenCalledOnce();
        h.disposeBeep();
        expect(oscillator.disconnect).toHaveBeenCalledOnce();
    });

    it("reuses the context and replaces overlapping tones", () => {
        const h = harness();
        h.playBeep(tone);
        h.playBeep({ frequency: 1200, duration: 250, volume: 0.3 });
        expect(h.contexts).toHaveLength(1);
        const c = h.contexts[0];
        expect(c.oscillators).toHaveLength(2);
        expect(c.oscillators[0].disconnect).toHaveBeenCalledOnce();
        expect(c.oscillators[1].frequency.setValueAtTime).toHaveBeenCalledWith(1200, 10);
        h.disposeBeep();
        h.disposeBeep();
        expect(c.oscillators[1].disconnect).toHaveBeenCalledOnce();
        expect(c.close).toHaveBeenCalledOnce();
        expect(h.playBeep(tone)).toBe(true);
        h.unlockBeep({ isTrusted: true });
        expect(h.contexts).toHaveLength(1);
    });

    it("drops blocked beeps without replaying them after a trusted gesture", async () => {
        const h = harness("suspended");
        h.playBeep(tone);
        h.playBeep(tone);
        const c = h.contexts[0];
        h.unlockBeep({ isTrusted: false });
        expect(c.resume).not.toHaveBeenCalled();
        expect(c.oscillators).toHaveLength(0);
        h.unlockBeep({ isTrusted: true });
        await Promise.resolve();
        expect(c.resume).toHaveBeenCalledOnce();
        expect(c.oscillators).toHaveLength(0);
        h.playBeep(tone);
        expect(c.oscillators).toHaveLength(1);
    });

    it("unlocks before an asynchronous server reply and handles interrupted audio", async () => {
        const h = harness("interrupted");
        h.unlockBeep({ isTrusted: true });
        await Promise.resolve();
        h.playBeep(tone);
        expect(h.contexts[0].oscillators).toHaveLength(1);
    });

    it("removes every capture listener when disposed", () => {
        const h = harness();
        const remove = vi.spyOn(h.window, "removeEventListener");
        h.disposeBeep();
        for (const type of ["pointerdown", "touchend", "click", "keydown"]) {
            expect(remove).toHaveBeenCalledWith(type, h.unlockBeep, true);
        }
    });

    it.each(["hide", "fail", "disposeBeep"])("does not start audio after %s", method => {
        const h = harness();
        h[method]();
        h.unlockBeep({ isTrusted: true });
        expect(h.playBeep(tone)).toBe(true);
        expect(h.contexts).toHaveLength(0);
    });

    it("accepts silent commands and unsupported browsers without failing the protocol", () => {
        const h = harness();
        expect(h.playBeep({ ...tone, volume: 0 })).toBe(true);
        expect(h.contexts).toHaveLength(0);
        delete h.window.AudioContext;
        expect(h.playBeep(tone)).toBe(true);
    });

    it("contains construction, playback, resume and close failures", async () => {
        const h = harness();
        h.window.AudioContext = class {
            constructor() {
                throw new Error("Unavailable");
            }
        };
        expect(h.playBeep(tone)).toBe(true);
        expect(() => h.unlockBeep({ isTrusted: true })).not.toThrow();
        const next = harness();
        next.playBeep(tone);
        const c = next.contexts[0];
        c.createGain = () => {
            throw new Error("Audio device lost");
        };
        expect(next.playBeep(tone)).toBe(true);
        expect(c.oscillators[1].disconnect).toHaveBeenCalledOnce();
        c.state = "suspended";
        c.resume = () => Promise.reject(new Error("Denied"));
        next.unlockBeep({ isTrusted: true });
        c.close = () => Promise.reject(new Error("Already closing"));
        next.disposeBeep();
        await Promise.resolve();
    });

    it.each([
        { frequency: 19 },
        { frequency: 20001 },
        { frequency: 880.5 },
        { frequency: "880" },
        { duration: 9 },
        { duration: 5001 },
        { duration: Infinity },
        { volume: -0.01 },
        { volume: 1.01 },
        { volume: NaN },
        { volume: "0.15" }
    ])("rejects malformed command %o before touching audio", invalid => {
        const h = harness();
        expect(h.playBeep({ ...tone, ...invalid })).toBe(false);
        expect(h.contexts).toHaveLength(0);
    });
});
