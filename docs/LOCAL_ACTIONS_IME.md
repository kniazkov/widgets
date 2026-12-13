# Local actions and IME

[Full contract, integration example and limitations (Russian)](LOCAL_ACTIONS_IME.ru.md).

Use `button.onClickOnClient(new Focus(editor))`, `ScrollIntoView`, `SelectText`,
`OpenPage` or `OpenPageInNewTab`. Local actions run synchronously in the click handler,
including keyboard button activation, through a strict allowlist separate from server updates.
Only HTTP(S)/relative navigation URLs are allowed. No code strings are evaluated.
Local UI effects do not authorize business operations and are not rolled back on server rejection.
A new tab may still be blocked by browser policy; delayed/server-triggered opening cannot
preserve the original user activation.

Use `EditSelection.insert(editor, text, reveal)`, `wrap(editor, before, after, reveal)`
or `prefixLines(editor, prefix, reveal)` to edit the browser's current selection.
Insertion replaces the selection or inserts at the caret. Wrapping keeps the
original text selected, or puts a collapsed caret between the two markers when
nothing is selected. A line prefix affects only lines touched by the selection; a
selection ending exactly at the next line's start does not include that next line.
Pass `true` to focus and scroll the editor into view in the same click.

The edit is all-or-nothing: an unavailable, read-only, disabled or composing editor
is left untouched. A native maximum length applies in UTF-16 units, and a single-line
input rejects line breaks. The normal input event applies debounce and stale-echo
protection. Moving focus to an editing button does not flush the text beforehand;
if the click also sends a business command, only the final text is flushed before it.
An ordinary blur or form submit still flushes pending committed input.

`InputField.setInputDebounce(0..2000)` configures trailing-edge delivery, immediate by default.
Committed text flushes before blur and business commands. Intermediate IME input stays local;
compositionend and the duplicate final input submit once. Deferred normalization cannot replace
newer unacknowledged input or move its caret. Disposal cancels scheduled input.

For a one-time scroll from Java, first attach the target to the page and then call
`root.scrollIntoView(target)` or `root.scrollIntoView(target, true)` for a brief outline.
For a link from another page, pass the destination ID in the URL; its page builder resolves
the ID, attaches the target, and calls this method. The browser waits for the final update
batch and page mount. Only the latest command in the batch is used; an unavailable target
is ignored. Back and Forward restore the entry's scroll position rather than replaying the
initial command. The highlight changes no style or color model. A detached or foreign target
is rejected on the server; a target removed before browser delivery does nothing. The local
`ScrollIntoView` click action continues to run immediately without a round trip.

Run `com.kniazkov.widgets.example.LocalActions` for the integration example. Existing widgets
are reused without visual changes. Browser tests exercise composition event sequences; actual
OS IME/virtual keyboard behavior still requires manual verification on the target platform.
