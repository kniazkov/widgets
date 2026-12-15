# Following a growing page

For a live thread or log, opt one attached `Panel` into page-tail following:

```java
final Panel messages = new Panel();
root.add(messages);
messages.setFollowPageTail(true);
// A LiveRecordPanel binding or ordinary Panel.add calls can append the blocks.
root.add(new Section(new TextWidget("Reply"), new TextArea()));
```

The browser checks the **page** bottom before the first append in a batch.
If the reader is already within 24 CSS pixels of the bottom, it keeps the
bottom visible after layout, including the reply controls below the list.
Appending in another panel, inserting before existing messages, or moving an
existing child does not start following. The feature is off by default, and
the most recently enabled panel is the page's follow target.

Scrolling away, navigating, or explicitly scrolling to a widget takes
precedence. The next append follows again if the reader has returned to the
bottom. Initial rendering and history restoration are not overwritten.
Following a late image resize does not replace the editor, change focus or
touch text selection. Call `messages.setFollowPageTail(false)` to disable it.

Run `./run.sh com.kniazkov.widgets.example.PageTailExample 8080` and open
`http://localhost:8080/page-tail` in two windows. Scroll one down to the reply
form, leave the other partway up, and click **Append messages**. Add
`?follow=off` to compare with the default behavior.
