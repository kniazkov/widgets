import { JSDOM } from "jsdom";
import { afterEach, expect, test } from "vitest";
import { readScript, readScriptGroup } from "./helpers/scripts.js";
let dom;
afterEach(() => dom?.window.close());
function harness(type = "input field") {
    dom = new JSDOM("<!doctype html><body></body>", {
        runScripts: "outside-only",
        url: "https://example.com/"
    });
    dom.window
        .eval(`${readScript("options.js")}\n${readScriptGroup("shared")}\n${readScriptGroup("widgets")}\n${readScriptGroup("client")}
        sendSynchronizeRequest = () => {};
        const timers = [];
        window.setTimeout = fn => { const t={fn,active:true}; timers.push(t); return t; };
        window.clearTimeout = t => { if(t) t.active=false; };
        createWidget({type:${JSON.stringify(type)},widget:'#1'});
        createWidget({type:'button',widget:'#2'});
        const editor=widgets['#1'], button=widgets['#2'];
        document.body.append(editor,button);
        editor.getClientRects = () => [{}];
        button._events.click = true;
        window.h = {editor,button,events,setText,setClientEventAction,setInputDebounce,sendEventToServer,
          disposeWidget, validLocalAction, pauseWidgetSubtree, resumeWidgetSubtree, setKeyboardShortcuts,
          tick: () => { for(const t of timers.splice(0)) if(t.active)t.fn(); },
          ack: (id,text) => { removeProcessedEvents('#'+id); if(text!==undefined)setText({widget:'#1',text}); reconcileTextInputs(); }};`);
    return dom.window.h;
}
function input(h, text, composing = false) {
    h.editor.value = text;
    h.editor.dispatchEvent(
        new dom.window.InputEvent("input", { bubbles: true, isComposing: composing })
    );
}
function composition(h, type) {
    h.editor.dispatchEvent(new dom.window.CompositionEvent(type, { bubbles: true }));
}

test("composition updates stay local; compositionend and final input submit once", () => {
    const h = harness();
    h.editor.focus();
    composition(h, "compositionstart");
    input(h, "n", true);
    composition(h, "compositionupdate");
    input(h, "你", true);
    h.setText({ widget: "#1", text: "old response" });
    expect(h.editor.value).toBe("你");
    expect(h.events).toHaveLength(0);
    composition(h, "compositionend");
    input(h, "你");
    expect(h.events.map(e => e.data.text)).toEqual(["你"]);
    h.editor.blur();
    h.ack(1, "你");
    expect(h.editor.value).toBe("你");
});

test("blur before compositionend does not send or overwrite intermediate text", () => {
    const h = harness();
    h.editor.focus();
    composition(h, "compositionstart");
    input(h, "あ", true);
    h.editor.blur();
    h.setText({ widget: "#1", text: "stale" });
    h.ack(0);
    expect(h.events).toHaveLength(0);
    expect(h.editor.value).toBe("あ");
    composition(h, "compositionend");
    input(h, "あ");
    expect(h.events).toHaveLength(1);
});

test("debounce retains caret and flushes text before a business click exactly once", () => {
    const h = harness();
    h.editor.focus();
    h.setInputDebounce({ widget: "#1", milliseconds: 200 });
    input(h, "abc");
    input(h, "abXc");
    h.editor.setSelectionRange(3, 3);
    h.setText({ widget: "#1", text: "abc" });
    h.ack(0);
    expect(h.editor.value).toBe("abXc");
    expect(h.editor.selectionStart).toBe(3);
    expect(h.events).toHaveLength(0);
    h.sendEventToServer(h.button, "click", {});
    h.tick();
    expect(h.events.map(e => e.type)).toEqual(["text input", "click"]);
    expect(h.events[0].data.text).toBe("abXc");
});

test("an old acknowledgement cannot revive a stale value after blur", () => {
    const h = harness();
    h.editor.focus();
    input(h, "a");
    input(h, "ab");
    h.ack(1, "a");
    h.editor.blur();
    expect(h.editor.value).toBe("ab");
    h.ack(2);
    expect(h.editor.value).toBe("ab");
});

test("debounce emits the latest edit and disposal cancels scheduled input", () => {
    const h = harness();
    h.editor.focus();
    h.setInputDebounce({ widget: "#1", milliseconds: 200 });
    input(h, "a");
    input(h, "abc");
    h.tick();
    expect(h.events.map(e => e.data.text)).toEqual(["abc"]);
    input(h, "later");
    h.disposeWidget({ widget: "#1" });
    h.tick();
    expect(h.events).toHaveLength(1);
});

test("local focus and selection happen synchronously and survive a rejected business action", () => {
    const h = harness();
    expect(
        h.setClientEventAction({
            widget: "#2",
            event: "click",
            clientAction: { action: "focus widget", target: "#1" }
        })
    ).toBe(true);
    h.sendEventToServer(h.button, "click", {});
    expect(dom.window.document.activeElement).toBe(h.editor);
    expect(h.events).toHaveLength(1);
    // A rejected event is acknowledged without application updates; local UI is not a transaction.
    h.ack(1);
    expect(dom.window.document.activeElement).toBe(h.editor);
    h.editor.value = "abcdef";
    h.setClientEventAction({
        widget: "#2",
        event: "click",
        clientAction: { action: "select text", target: "#1", start: 1, end: 4 }
    });
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.selectionStart).toBe(1);
    expect(h.editor.selectionEnd).toBe(4);
    h.button.disabled = true;
    h.editor.setSelectionRange(0, 0);
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.selectionEnd).toBe(0);
});

test("local registry rejects server mutation actions, code, bad ranges and unsafe URLs", () => {
    const h = harness();
    for (const action of [
        { action: "set text", widget: "#1", text: "forged" },
        { action: "reset" },
        { action: "__proto__" },
        { action: "focus widget", target: "#1", code: "alert(1)" },
        { action: "select text", target: "#1", start: 3, end: 1 },
        { action: "open page in new tab", href: "javascript:alert(1)" },
        { action: "go to page", href: "data:text/html,test" }
    ])
        expect(h.setClientEventAction({ widget: "#2", event: "click", clientAction: action })).toBe(
            false
        );
    expect(h.validLocalAction({ action: "open page in new tab", href: "/safe" })).toBe(true);
});

test.each(["input field", "suggestion field"])(
    "detaching composition in %s cancels the draft without disabling input",
    type => {
        const h = harness(type);
        h.editor.focus();
        h.setKeyboardShortcuts({ widget: "#1", shortcuts: ["DOWN:Enter:0000:1"] });
        composition(h, "compositionstart");
        input(h, "未確定", true);
        h.pauseWidgetSubtree(h.editor);
        h.editor.remove();
        dom.window.document.body.append(h.editor);
        h.resumeWidgetSubtree(h.editor);
        expect(h.editor.value).toBe("");
        expect(h.events).toHaveLength(0);
        input(h, "after");
        h.editor.dispatchEvent(
            new dom.window.KeyboardEvent("keydown", { key: "Enter", bubbles: true })
        );
        expect(h.events.map(e => e.type)).toEqual(["text input", "keyboard"]);
    }
);

function editAction(h, operation, text, extra = {}) {
    return h.setClientEventAction({
        widget: "#2",
        event: "click",
        clientAction: {
            action: "edit selection",
            target: "#1",
            operation,
            text,
            reveal: false,
            ...extra
        }
    });
}

test("insertion uses the live draft and a business click flushes only the final edit", () => {
    const h = harness();
    h.editor.focus();
    h.setInputDebounce({ widget: "#1", milliseconds: 200 });
    input(h, "т🙂ст");
    h.editor.setSelectionRange(3, 3);
    expect(editAction(h, "insert", "е")).toBe(true);
    const press = new dom.window.MouseEvent("mousedown", { bubbles: true, cancelable: true });
    expect(h.button.dispatchEvent(press)).toBe(false);
    h.sendEventToServer(h.button, "click", {});
    h.tick();
    expect(h.events.map(e => e.type)).toEqual(["text input", "click"]);
    expect(h.events[0].data.text).toBe("т🙂ест");
    expect(h.editor.selectionStart).toBe(4);
    expect(h.editor.selectionEnd).toBe(4);
});

test("a keyboard toolbar focus transition preserves an unflushed edit and wraps the caret", () => {
    const h = harness("text area");
    h.button._events.click = false;
    h.editor.focus();
    h.setInputDebounce({ widget: "#1", milliseconds: 200 });
    input(h, "К🙂");
    h.editor.setSelectionRange(1, 1);
    let scrolled = false;
    h.editor.scrollIntoView = () => {
        scrolled = true;
    };
    expect(editAction(h, "wrap", "[", { suffix: "]", reveal: true })).toBe(true);
    h.button.focus();
    expect(h.events).toHaveLength(0);
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.value).toBe("К[]🙂");
    expect([h.editor.selectionStart, h.editor.selectionEnd]).toEqual([2, 2]);
    expect(scrolled).toBe(true);
    expect(dom.window.document.activeElement).toBe(h.editor);
    h.tick();
    expect(h.events.map(e => e.data.text)).toEqual(["К[]🙂"]);
});

test("line prefixes exclude an untouched following line and retain the selected content", () => {
    const h = harness("text area");
    h.button._events.click = false;
    h.editor.value = "A🙂\nБ\nC";
    h.editor.setSelectionRange(1, 6, "backward");
    expect(editAction(h, "prefix lines", "> ")).toBe(true);
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.value).toBe("> A🙂\n> Б\nC");
    expect([h.editor.selectionStart, h.editor.selectionEnd]).toEqual([3, 10]);
    expect(h.editor.selectionDirection).toBe("backward");
    expect(h.events.map(e => e.data.text)).toEqual(["> A🙂\n> Б\nC"]);
});

test("a stale acknowledgement cannot restore pre-format text before immediate submit", () => {
    const h = harness();
    h.editor.focus();
    input(h, "old");
    h.setInputDebounce({ widget: "#1", milliseconds: 200 });
    input(h, "новое");
    h.editor.setSelectionRange(0, 5);
    h.button._events.click = false;
    expect(editAction(h, "wrap", "*", { suffix: "*" })).toBe(true);
    h.sendEventToServer(h.button, "click", {});
    h.ack(1, "OLD");
    expect(h.editor.value).toBe("*новое*");
    h.button._events.submit = true;
    h.sendEventToServer(h.button, "submit", {});
    h.tick();
    expect(h.events.map(e => e.type)).toEqual(["text input", "submit"]);
    expect(h.events[0].data.text).toBe("*новое*");
    h.editor.blur();
    h.ack(2, "*новое*");
    expect(h.editor.value).toBe("*новое*");
});

test("unsafe targets, composition, invalid ranges and over-limit edits leave selection and draft", () => {
    const h = harness();
    h.button._events.click = false;
    h.editor.value = "🙂а";
    h.editor.setSelectionRange(1, 1);
    expect(editAction(h, "insert", "x")).toBe(true);
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.selectionStart).toBe(1);
    h.editor.setSelectionRange(2, 2);
    h.editor.maxLength = 3;
    h.sendEventToServer(h.button, "click", {});
    h.editor.removeAttribute("maxlength");
    h.editor.readOnly = true;
    h.sendEventToServer(h.button, "click", {});
    h.editor.readOnly = false;
    h.editor.disabled = true;
    h.sendEventToServer(h.button, "click", {});
    h.editor.disabled = false;
    composition(h, "compositionstart");
    h.sendEventToServer(h.button, "click", {});
    expect(h.events).toHaveLength(0);
    // Clear only the test IME flag: composing text is covered by the separate lifecycle tests.
    h.editor._composingText = false;
    h.editor.parentElement.setAttribute("inert", "");
    h.sendEventToServer(h.button, "click", {});
    h.editor.parentElement.removeAttribute("inert");
    h.editor.remove();
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.value).toBe("🙂а");
    expect(h.events).toHaveLength(0);
});

test("edit action validates each operation and refuses a newline in a single-line input", () => {
    const h = harness();
    h.button._events.click = false;
    for (const [operation, text, extra] of [
        ["unknown", "x", {}],
        ["insert", "", {}],
        ["insert", "x", { suffix: "y" }],
        ["insert", "x", { reveal: "yes" }],
        ["insert", "\ud800", {}],
        ["insert", "x".repeat(65537), {}],
        ["wrap", "x", {}],
        ["wrap", "", { suffix: "" }],
        ["prefix lines", "x\ny", {}],
        ["prefix lines", "", {}]
    ])
        expect(editAction(h, operation, text, extra)).toBe(false);
    h.editor.value = "still here";
    expect(editAction(h, "insert", "two\nlines")).toBe(true);
    h.sendEventToServer(h.button, "click", {});
    expect(h.editor.value).toBe("still here");
    expect(h.events).toHaveLength(0);
});
