import { expect, test } from "@playwright/test";

const editorOf = page => page.getByRole("textbox", { name: "IME editor" });

async function delayedTransport(page) {
    await page.addInitScript(() => {
        const send = XMLHttpRequest.prototype.send;
        window.pendingSyncs = [];
        window.holdSyncs = false;
        window.releaseSyncs = () => {
            window.holdSyncs = false;
            for (const fn of window.pendingSyncs.splice(0)) fn();
        };
        XMLHttpRequest.prototype.send = function (body) {
            if (
                window.holdSyncs &&
                body instanceof FormData &&
                body.get("action") === "synchronize"
            ) {
                window.pendingSyncs.push(() => send.call(this, body));
                return;
            }
            return send.call(this, body);
        };
    });
}
async function hold(page) {
    await Promise.all(
        page.frames().map(f =>
            f.evaluate(() => {
                window.holdSyncs = true;
            })
        )
    );
}
async function release(page) {
    await Promise.all(page.frames().map(f => f.evaluate(() => window.releaseSyncs?.())));
}

test("focus and selection do not wait for RTT or roll back on business rejection", async ({
    page
}) => {
    await delayedTransport(page);
    await page.goto("/local-actions");
    const editor = editorOf(page);
    await expect(editor).toHaveValue("abcdef");
    await hold(page);
    await page
        .getByRole("button", { name: "Local focus and rejected command", exact: true })
        .click();
    await expect(editor).toBeFocused();
    await expect(page.getByText("No business command", { exact: true })).toBeVisible();
    await page.getByRole("button", { name: "Select characters 1 to 4", exact: true }).click();
    expect(await editor.evaluate(e => [e.selectionStart, e.selectionEnd])).toEqual([1, 4]);
    await release(page);
    await expect(page.getByText("Business command rejected", { exact: true })).toBeVisible();
    await expect(editor).toBeFocused();
});

test("rapid input under delayed responses preserves caret and flushes before Enter", async ({
    page
}) => {
    await delayedTransport(page);
    await page.goto("/local-actions");
    const editor = editorOf(page);
    await expect(editor).toHaveValue("abcdef");
    await editor.fill("a");
    await hold(page);
    await editor.fill("ab");
    await editor.press("ArrowLeft");
    await editor.press("x");
    await expect(editor).toHaveValue("axb");
    expect(await editor.evaluate(e => e.selectionStart)).toBe(2);
    await editor.press("Enter");
    await release(page);
    await expect(page.getByText("Submitted: AXB", { exact: true })).toBeVisible();
    await expect(page.getByText("Committed edits: 1", { exact: true })).toBeVisible();
    await expect(editor).toHaveValue("axb");
    expect(await editor.evaluate(e => e.selectionStart)).toBe(2);
    await editor.press("Tab");
    await expect(editor).toHaveValue("AXB");
});

test("composition sequence submits only committed text and ignores duplicate final input", async ({
    page
}) => {
    await page.goto("/local-actions");
    const editor = editorOf(page);
    await expect(editor).toHaveValue("abcdef");
    await editor.focus();
    await editor.evaluate(e => {
        e.dispatchEvent(new CompositionEvent("compositionstart", { bubbles: true }));
        e.value = "ni";
        e.dispatchEvent(new InputEvent("input", { bubbles: true, isComposing: true }));
        e.dispatchEvent(new CompositionEvent("compositionupdate", { bubbles: true, data: "你" }));
        e.value = "你";
        e.dispatchEvent(new InputEvent("input", { bubbles: true, isComposing: true }));
    });
    await expect(page.getByText("Committed edits: 0", { exact: true })).toBeVisible();
    await editor.evaluate(e => {
        e.dispatchEvent(new CompositionEvent("compositionend", { bubbles: true, data: "你" }));
        e.dispatchEvent(new InputEvent("input", { bubbles: true, isComposing: false }));
    });
    await expect(page.getByText("Committed edits: 1", { exact: true })).toBeVisible();
    await expect(editor).toHaveValue("你");
    await editor.press("Tab");
    await expect(page.getByText("Committed edits: 1", { exact: true })).toBeVisible();
});

test("new tab opens within the original click and has no opener", async ({ page }) => {
    await page.goto("/local-actions");
    await expect(editorOf(page)).toHaveValue("abcdef");
    const popup = page.context().waitForEvent("page");
    await page.getByRole("button", { name: "Open example in new tab", exact: true }).click();
    const opened = await popup;
    await expect(opened).toHaveURL(/\/local-actions$/);
    expect(await opened.evaluate(() => window.opener)).toBeNull();
    await opened.close();
});

const formatting = page => page.getByRole("textbox", { name: "Formatting editor" });
const toolbar = (page, name) => page.getByRole("button", { name, exact: true });
const committed = (page, count) =>
    page.getByText("Committed formatting edits: " + count, { exact: true });

test("mouse insertion uses the middle of the unsent Cyrillic draft before form submit", async ({
    page
}) => {
    await delayedTransport(page);
    await page.goto("/local-actions");
    const editor = formatting(page);
    await expect(editor).toHaveValue("");
    await hold(page);
    await editor.fill("мо🙂ст");
    await editor.evaluate(node => node.setSelectionRange(4, 4));
    await toolbar(page, "Insert star").click();
    await expect(editor).toHaveValue("мо🙂★ст");
    await expect(editor).toBeFocused();
    expect(await editor.evaluate(node => [node.selectionStart, node.selectionEnd])).toEqual([5, 5]);
    await expect(committed(page, 0)).toBeVisible();

    await toolbar(page, "Submit formatted draft").click();
    await release(page);
    await expect(page.getByText("Submitted formatted: мо🙂★ст")).toBeVisible();
    await expect(committed(page, 1)).toBeVisible();
});

test("keyboard activates wrap with an empty selection and prefixes selected lines", async ({
    page
}) => {
    await page.goto("/local-actions");
    const editor = formatting(page);
    await expect(editor).toHaveValue("");
    await editor.fill("🙂");
    await editor.evaluate(node => node.setSelectionRange(0, 0));
    await editor.press("Tab");
    const insert = toolbar(page, "Insert star");
    // Some browser keyboard policies skip buttons in Tab navigation; activate the button by key.
    if (await insert.evaluate(node => node === document.activeElement)) await insert.press("Tab");
    await toolbar(page, "Wrap in bold markers").press("Enter");
    await expect(editor).toHaveValue("****🙂");
    expect(await editor.evaluate(node => [node.selectionStart, node.selectionEnd])).toEqual([2, 2]);

    await editor.fill("А🙂\nБ\nВ");
    await editor.evaluate(node => node.setSelectionRange(1, 6));
    await toolbar(page, "Quote selected lines").press("Space");
    await expect(editor).toHaveValue("> А🙂\n> Б\nВ");
    expect(await editor.evaluate(node => [node.selectionStart, node.selectionEnd])).toEqual([
        3, 10
    ]);
});

test("formatting rejects length overflow and does not edit active IME composition", async ({
    page
}) => {
    await page.goto("/local-actions");
    const editor = formatting(page);
    await expect(editor).toHaveValue("");
    await editor.fill("x".repeat(128));
    await toolbar(page, "Insert star").click();
    await expect(editor).toHaveValue("x".repeat(128));
    await editor.evaluate(node => {
        node.dispatchEvent(new CompositionEvent("compositionstart", { bubbles: true }));
        node.value = "未確定";
        node.dispatchEvent(new InputEvent("input", { bubbles: true, isComposing: true }));
    });
    await toolbar(page, "Wrap in bold markers").click();
    await expect(editor).toHaveValue("未確定");
});
