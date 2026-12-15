/*
 * Copyright (c) 2026 Ivan Kniazkov
 */

function validLocalAction(action) {
    if (!action || typeof action !== "object") return false;
    const fields = (...names) =>
        Object.keys(action).length === names.length &&
        names.every(key => Object.hasOwn(action, key));
    if (["go to page", "open page in new tab"].includes(action.action)) {
        if (!fields("action", "href") || typeof action.href !== "string") return false;
        try {
            return ["http:", "https:"].includes(new URL(action.href, document.baseURI).protocol);
        } catch {
            return false;
        }
    }
    if (typeof action.target !== "string" || !/^#[1-9][0-9]*$/.test(action.target)) return false;
    if (["focus widget", "scroll to widget"].includes(action.action))
        return fields("action", "target");
    if (action.action === "edit selection") {
        if (!validEditText(action.text) || typeof action.reveal !== "boolean") return false;
        const common = ["action", "target", "operation", "text", "reveal"];
        if (action.operation === "wrap")
            return (
                fields(...common, "suffix") &&
                validEditText(action.suffix) &&
                (action.text.length > 0 || action.suffix.length > 0)
            );
        return (
            fields(...common) &&
            action.text.length > 0 &&
            (action.operation === "insert" ||
                (action.operation === "prefix lines" && !/[\r\n]/.test(action.text)))
        );
    }
    return (
        action.action === "select text" &&
        fields("action", "target", "start", "end") &&
        Number.isSafeInteger(action.start) &&
        Number.isSafeInteger(action.end) &&
        action.start >= 0 &&
        action.end >= action.start &&
        action.end <= 65536
    );
}

// This allowlist is deliberately separate from the server update dispatcher.
function performLocalAction(source, event, action) {
    if (
        !validLocalAction(action) ||
        source.disabled ||
        source._treePaused ||
        source.isConnected === false
    )
        return false;
    // Navigation/popup actions require an explicit user activation, never an input echo or timer.
    if (event !== "click") return false;
    if (action.action === "open page in new tab") {
        openPageInNewTab(action);
        return true;
    }
    if (action.action === "go to page") {
        goToPage(action);
        return true;
    }
    const target = widgets[action.target];
    if (!availableLocalTarget(target)) return false;
    if (action.action === "edit selection") return editLocalSelection(target, action);
    if (action.action === "scroll to widget") {
        if (typeof cancelPageTail === "function") cancelPageTail();
        target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
    } else if (action.action === "focus widget") {
        target.focus({ preventScroll: true });
    } else {
        if (!target.setSelectionRange || target._composingText) return false;
        try {
            target.focus({ preventScroll: true });
            target.setSelectionRange(action.start, action.end);
        } catch {
            return false;
        }
    }
    return true;
}

function availableLocalTarget(target) {
    return (
        target?.isConnected &&
        !target._treePaused &&
        !target.disabled &&
        !target.closest("[hidden], [inert]") &&
        target.getClientRects().length > 0
    );
}

function validEditText(text) {
    return typeof text === "string" && text.length <= 65536 && !/[\uD800-\uDFFF]/u.test(text);
}

// Moving focus onto an editing control must not flush the draft before that edit.
function isLocalEditingControl(source, target) {
    const action = source?._clientActions?.click;
    return (
        action?.action === "edit selection" &&
        action.target === target?._id &&
        source.isConnected &&
        !source.disabled &&
        !source._treePaused &&
        !source.closest("[hidden], [inert]") &&
        availableLocalTarget(target) &&
        !target.readOnly
    );
}

function splitsSurrogatePair(value, offset) {
    const before = value.charCodeAt(offset - 1),
        after = value.charCodeAt(offset);
    return before >= 0xd800 && before <= 0xdbff && after >= 0xdc00 && after <= 0xdfff;
}

function editLocalSelection(target, action) {
    if (
        !target._flushTextInput ||
        target.readOnly ||
        target.matches(":disabled") ||
        target._composingText
    )
        return false;
    const value = target.value;
    const start = target.selectionStart,
        end = target.selectionEnd;
    const direction = target.selectionDirection;
    if (
        typeof value !== "string" ||
        !Number.isInteger(start) ||
        !Number.isInteger(end) ||
        start < 0 ||
        end < start ||
        end > value.length ||
        splitsSurrogatePair(value, start) ||
        splitsSurrogatePair(value, end)
    )
        return false;
    const limit = target.maxLength >= 0 ? Math.min(65536, target.maxLength) : 65536;
    const multiline = target.tagName === "TEXTAREA";
    const text = action.text.replace(/\r\n?/g, "\n");
    const suffix = action.suffix?.replace(/\r\n?/g, "\n") ?? "";
    if (!multiline && (text.includes("\n") || suffix.includes("\n"))) return false;
    const result = selectionEdit(value, start, end, action.operation, text, suffix, limit);
    if (!result) return false;
    if (action.reveal) target.focus({ preventScroll: true });
    const changed = result.value !== target.value;
    if (changed) target.value = result.value;
    target.setSelectionRange(result.start, result.end, result.direction ?? direction);
    if (changed) {
        // Use the ordinary input path for buffering, event order, and stale-echo protection.
        target.dispatchEvent(
            new InputEvent("input", { bubbles: true, inputType: "insertReplacementText" })
        );
    }
    if (action.reveal)
        target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
    return true;
}

function selectionEdit(value, start, end, operation, text, suffix, limit) {
    if (operation === "insert") {
        if (value.length - (end - start) + text.length > limit) return null;
        return {
            value: value.slice(0, start) + text + value.slice(end),
            start: start + text.length,
            end: start + text.length,
            direction: "none"
        };
    }
    if (operation === "wrap") {
        if (value.length + text.length + suffix.length > limit) return null;
        return {
            value:
                value.slice(0, start) + text + value.slice(start, end) + suffix + value.slice(end),
            start: start + text.length,
            end: end + text.length
        };
    }
    const lineStart = start === 0 ? 0 : value.lastIndexOf("\n", start - 1) + 1;
    // The next line is untouched when the exclusive end is just beyond its preceding break.
    const last = end > start && value[end - 1] === "\n" ? end - 1 : end;
    const newline = value.indexOf("\n", last);
    const lineEnd = newline < 0 ? value.length : newline;
    const lines = value.slice(lineStart, lineEnd).split("\n");
    const added = lines.length * text.length;
    // Check before allocating a prefixed string: one large prefix may expand many lines.
    if (value.length + added > limit) return null;
    const prefixed = text + lines.join("\n" + text);
    return {
        value: value.slice(0, lineStart) + prefixed + value.slice(lineEnd),
        start: start + text.length,
        end: end + added
    };
}
