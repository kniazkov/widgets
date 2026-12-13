import { expect, test } from "@playwright/test";

async function observeScrolls(page) {
    await page.addInitScript(() => {
        const original = Element.prototype.scrollIntoView;
        window.pageTargetScrolls = [];
        Element.prototype.scrollIntoView = function (...args) {
            const text = this.textContent.trim();
            if (text === "First page target" || text === "Second page target") {
                window.pageTargetScrolls.push(text);
            }
            return original.apply(this, args);
        };
    });
    return () => page.evaluate(() => window.pageTargetScrolls);
}

test("direct URL scrolls only after a multi-batch snapshot", async ({ page }) => {
    const scrolls = await observeScrolls(page);
    const frames = [];
    page.on("response", async response => {
        if (response.request().postData()?.includes('name="action"\r\n\r\nsynchronize\r\n')) {
            frames.push(await response.json());
        }
    });
    await page.goto("/page-scroll?target=first");
    await expect(page.getByText("First page target", { exact: true })).toBeInViewport();
    expect(frames.some(frame => frame.snapshot && frame.moreUpdates)).toBe(true);
    expect(frames.some(frame => frame.updateBase > 0 && !frame.moreUpdates)).toBe(true);
    expect(
        frames.some(
            frame =>
                frame.moreUpdates &&
                frame.updates.some(update => update.action === "scroll page to widget")
        )
    ).toBe(true);
    expect(await scrolls()).toEqual(["First page target"]);
});

test("same-tab navigation, another target, highlight and Back retain page scroll", async ({
    page
}) => {
    const scrolls = await observeScrolls(page);
    await page.goto("/local-actions");
    const first = page.getByText("First page target", { exact: true });
    const second = page.getByText("Second page target", { exact: true });
    await page.getByRole("link", { name: "Open first page target" }).click();
    await expect(page).toHaveURL(/\/page-scroll\?target=first$/);
    await expect(first).toBeInViewport();

    // Do not let Playwright scroll the top controls into view before the Java scroll.
    await page
        .getByRole("button", { name: "Highlight second target" })
        .evaluate(node => node.click());
    await expect(second).toBeInViewport();
    await expect(second).toHaveCSS("outline-color", "rgb(47, 129, 247)");
    await page
        .getByRole("button", { name: "Change second target color" })
        .evaluate(node => node.click());
    await expect(second).toHaveCSS("color", "rgb(110, 42, 154)");
    await expect(second).toHaveCSS("outline-style", "none");
    await expect(second).toHaveCSS("color", "rgb(110, 42, 154)");

    await page.evaluate(() => window.scrollTo(0, 400));
    await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(400);
    await page.getByRole("link", { name: "Back to local actions" }).evaluate(node => node.click());
    await page.getByRole("link", { name: "Open second page target" }).click();
    await expect(second).toBeInViewport();
    await page.goBack();
    await expect(page.getByRole("link", { name: "Open first page target" })).toBeVisible();
    await page.goBack();
    await expect(first).not.toBeInViewport();
    await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(400);
    expect(await scrolls()).toEqual([
        "First page target",
        "Second page target",
        "Second page target"
    ]);

    await page
        .getByRole("button", { name: "Scroll to second locally" })
        .evaluate(node => node.click());
    await expect(second).toBeInViewport();
    expect(await scrolls()).toHaveLength(4);
});
