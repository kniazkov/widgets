import { test, expect } from "@playwright/test";

for (const width of [320, 1280]) {
    test(`Markdown updates and scales at ${width}px`, async ({ page }) => {
        await page.setViewportSize({ width, height: 844 });
        await page.goto("/markdown");
        const document = page.locator(".widgets-markdown");
        await expect(document.getByRole("heading", { name: "Terms", exact: true })).toBeVisible();
        await expect(document.locator("strong")).toHaveText("carefully");
        await page.getByRole("button", { name: "Update document" }).click();
        await expect(document.getByRole("heading", { name: "Updated terms" })).toHaveCSS(
            "font-size",
            "32px"
        );
        await expect(document).toHaveCSS("font-size", "20px");
        await expect(document).toHaveCSS("font-family", "Georgia, serif");
        await expect(document.locator("ol > li")).toHaveCount(2);
        const long = "LongUnbrokenWord".repeat(80);
        const source = `# Edited\n\n**From editor**\n\n${long}\n\n\`\`\`\n${long}\n\`\`\`\n\n<img src=x onerror=alert(1)>`;
        await page.getByRole("textbox").fill(source);
        await expect(document.locator("strong")).toHaveText("From editor");
        await expect(document.locator("img")).toHaveCount(0);
        const dimensions = await document.evaluate(el => ({
            width: el.clientWidth,
            scroll: el.scrollWidth
        }));
        expect(dimensions.scroll).toBeLessThanOrEqual(dimensions.width + 1);
        await page.getByRole("textbox").fill("");
        await expect(document).toBeEmpty();
    });
}

const message = page => page.locator('[aria-label="Short message preview"]');

test("short-message Markdown preserves line breaks and only quotes a single marker", async ({
    page
}) => {
    await page.goto("/markdown-messages");
    const preview = message(page);
    await expect(
        page.locator('[aria-label="Document preview"] strong').filter({ hasText: "price" })
    ).toBeVisible();
    await expect(preview.locator("u")).toHaveText("Underlined");
    await expect(preview.locator("br")).toHaveCount(1);
    await expect(preview.locator("blockquote")).toHaveCSS("color", "rgb(0, 127, 0)");
    await expect(preview.getByText(">>123 stays text, not a quotation or link.")).toBeVisible();
    await expect(preview.locator("blockquote")).toHaveCount(1);
    await expect(preview.locator("a")).toHaveCount(1);
    await expect(preview.locator("pre code")).toHaveText("> **unformatted** ||value||");
    await expect(preview.locator("pre code")).toHaveCSS("font-family", "monospace");
});

test("spoilers toggle with mouse and keyboard and reset after replacing either model", async ({
    page
}) => {
    await page.goto("/markdown-messages");
    const preview = message(page);
    const spoiler = preview.getByRole("button", { name: "Spoiler" });
    const detail = preview.getByText("Hidden detail", { exact: true });
    await expect(spoiler).toHaveAttribute("aria-expanded", "false");
    await expect(detail).toBeHidden();
    await spoiler.click();
    await expect(spoiler).toHaveAttribute("aria-expanded", "true");
    await expect(detail).toBeVisible();
    await spoiler.press("Enter");
    await expect(detail).toBeHidden();
    await spoiler.press("Space");
    await expect(detail).toBeVisible();
    await page.getByRole("button", { name: "Replace model with identical text" }).click();
    await expect(spoiler).toHaveAttribute("aria-expanded", "false");
    await expect(detail).toBeHidden();
    await spoiler.click();
    await expect(detail).toBeVisible();
    await page.getByRole("button", { name: "Replace short message" }).click();
    await expect(detail).toHaveCount(0);
    const fresh = preview.getByText("Fresh answer");
    await expect(fresh).toBeHidden();
    await spoiler.click();
    await expect(fresh).toBeVisible();
});

test.describe("short-message spoilers on a touch viewport", () => {
    test.use({ hasTouch: true, viewport: { width: 390, height: 800 } });

    test("the same disclosure opens and closes with taps", async ({ page }) => {
        await page.goto("/markdown-messages");
        const preview = message(page);
        const spoiler = preview.getByRole("button", { name: "Spoiler" });
        const detail = preview.getByText("Hidden detail", { exact: true });
        await expect(detail).toBeHidden();
        await spoiler.tap();
        await expect(spoiler).toHaveAttribute("aria-expanded", "true");
        await expect(detail).toBeVisible();
        await spoiler.tap();
        await expect(spoiler).toHaveAttribute("aria-expanded", "false");
        await expect(detail).toBeHidden();
    });
});
