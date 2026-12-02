import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";

// Web Audio needs the document policy: user-gesture-required only gates cross-origin frames.
test.use({ launchOptions: { args: ["--autoplay-policy=document-user-activation-required"] } });

for (const gesture of ["click", "keyboard"]) {
    test(`beep plays after a ${gesture} and an asynchronous server reply`, async ({ page }) => {
        const script = `
            const pageContext = null;
            let clientDisposed = false, clientFailed = false;
            ${readFileSync("src/main/html/scripts/client/audio.js", "utf8")}
            window.stats = { started: 0, ended: 0 };
            const NativeAudioContext = window.AudioContext;
            window.AudioContext = class extends NativeAudioContext {
                createOscillator() {
                    const node = super.createOscillator();
                    window.stats.started++;
                    node.addEventListener("ended", () => window.stats.ended++);
                    return node;
                }
            };
            const command = { frequency: 880, duration: 120, volume: 0.15 };
            playBeep(command);
            // Capture before Playwright evaluation can grant transient user activation.
            window.initialAudio = {
                state: beepContext.state,
                started: window.stats.started,
                activated: navigator.userActivation.hasBeenActive
            };
            document.querySelector("button").onclick = () => setTimeout(() => playBeep(command), 30);
        `;
        await page.route("http://beep.test/", route =>
            route.fulfill({
                contentType: "text/html",
                body: '<button id="beep">Beep</button><script>' + script + "</script>"
            })
        );
        await page.goto("http://beep.test/");
        expect(await page.evaluate(() => window.initialAudio)).toEqual({
            state: "suspended",
            started: 0,
            activated: false
        });
        if (gesture === "click") {
            await page.getByRole("button").click();
        } else {
            await page.getByRole("button").focus();
            await page.keyboard.press("Enter");
        }
        await expect
            .poll(() => page.evaluate(() => window.stats))
            .toEqual({ started: 1, ended: 1 });
        expect(await page.evaluate(() => beepContext.state)).toBe("running");
        expect(await page.evaluate(() => beepTone === null)).toBe(true);
        await page.evaluate(() => {
            window.closedContext = beepContext;
            disposeBeep();
        });
        await expect.poll(() => page.evaluate(() => window.closedContext.state)).toBe("closed");
    });
}
