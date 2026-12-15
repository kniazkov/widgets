import { expect, test } from "@playwright/test";

const draft = page => page.getByRole("textbox", { name: "Reply draft" });
const messages = page => page.getByText(/^Thread message \d+$/);
const distance = page =>
    page.evaluate(() => document.scrollingElement.scrollHeight - innerHeight - scrollY);
const y = page => page.evaluate(() => scrollY);
const afterWheel = page =>
    page.evaluate(
        () =>
            new Promise(resolve => {
                let timer;
                const settled = () => {
                    clearTimeout(timer);
                    timer = setTimeout(() => {
                        removeEventListener("scroll", settled);
                        resolve(scrollY);
                    }, 180);
                };
                addEventListener("scroll", settled, { passive: true });
                settled();
            })
    );

const bottom = async page => {
    await page.evaluate(() => window.scrollTo(0, document.scrollingElement.scrollHeight));
    await expect.poll(() => distance(page)).toBeLessThan(3);
};
const clickControl = (page, name) =>
    page.getByRole("button", { name, exact: true }).evaluate(button => button.click());

async function open(page, path = "/page-tail") {
    await page.goto(path);
    await expect(draft(page)).toBeVisible();
    await expect.poll(() => messages(page).count()).toBeGreaterThanOrEqual(28);
}

test("only the bottom reader follows the same live update and both drafts stay intact", async ({
    page,
    browser
}) => {
    await page.setViewportSize({ width: 390, height: 650 });
    const baseURL = new URL("/", test.info().project.use.baseURL).href;
    const context = await browser.newContext({ baseURL, viewport: { width: 1280, height: 650 } });
    try {
        const reading = await context.newPage();
        await Promise.all([open(page), open(reading)]);
        const count = await messages(page).count();
        await reading.evaluate(() => scrollTo(0, 300));
        await expect.poll(() => y(reading)).toBe(300);
        await bottom(page);
        await draft(page).fill("An unfinished reply");
        await draft(page).evaluate(input => input.setSelectionRange(3, 10));

        await clickControl(reading, "Append messages");
        await expect(messages(page)).toHaveCount(count + 3);
        await expect(messages(reading)).toHaveCount(count + 3);
        await expect.poll(() => distance(page)).toBeLessThan(3);
        await expect(draft(page)).toBeInViewport();
        await expect(draft(page)).toBeFocused();
        await expect(draft(page)).toHaveValue("An unfinished reply");
        expect(
            await draft(page).evaluate(input => [input.selectionStart, input.selectionEnd])
        ).toEqual([3, 10]);
        expect(await y(reading)).toBe(300);
    } finally {
        await context.close();
    }
});

test("late image layout follows only until the reader scrolls away; going back down resumes", async ({
    page
}) => {
    let finish;
    const wait = new Promise(resolve => (finish = resolve));
    await page.route(/\/house\.png\?post=\d+$/, async route => {
        await wait;
        await route.fulfill({
            contentType: "image/svg+xml",
            body: '<svg xmlns="http://www.w3.org/2000/svg" width="100" height="420"><rect width="100" height="420" fill="blue"/></svg>'
        });
    });
    try {
        await open(page);
        const count = await messages(page).count();
        await bottom(page);
        await clickControl(page, "Append a picture");
        await expect(messages(page)).toHaveCount(count + 1);
        await expect.poll(() => distance(page)).toBeLessThan(3);
        finish();
        await expect
            .poll(() =>
                page
                    .getByRole("img", { name: "Post picture" })
                    .last()
                    .evaluate(img => img.naturalHeight)
            )
            .toBe(420);
        await expect.poll(() => distance(page)).toBeLessThan(3);

        const previous = await y(page);
        await page.mouse.move(240, 280);
        await page.mouse.wheel(0, -350);
        await expect.poll(() => y(page)).toBeLessThan(previous - 120);
        const reading = await afterWheel(page);
        await clickControl(page, "Append messages");
        await expect(messages(page)).toHaveCount(count + 4);
        expect(await y(page)).toBe(reading);

        await bottom(page);
        await clickControl(page, "Append messages");
        await expect(messages(page)).toHaveCount(count + 7);
        await expect.poll(() => distance(page)).toBeLessThan(3);
    } finally {
        finish();
    }
});

test("initial navigation, explicit scroll, Back, and disabled pages retain their own position", async ({
    page
}) => {
    await open(page);
    expect(await y(page)).toBe(0);
    await bottom(page);
    await clickControl(page, "Append messages");
    await expect.poll(() => distance(page)).toBeLessThan(3);
    await clickControl(page, "Show thread start");
    await expect(page.getByText("Live thread", { exact: true })).toBeInViewport();
    await page.evaluate(() => scrollTo(0, 230));
    await expect.poll(() => y(page)).toBe(230);
    await page.getByRole("link", { name: "Leave live thread" }).evaluate(link => link.click());
    await expect(page.getByRole("link", { name: "Open live thread" })).toBeVisible();
    await page.goBack();
    await expect.poll(() => y(page)).toBe(230);

    await open(page, "/page-tail?follow=off");
    const count = await messages(page).count();
    await bottom(page);
    await clickControl(page, "Append messages");
    await expect(messages(page)).toHaveCount(count + 3);
    await expect.poll(() => distance(page)).toBeGreaterThan(24);
});
