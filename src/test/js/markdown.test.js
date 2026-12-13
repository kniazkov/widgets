import { readScriptGroup } from "./helpers/scripts.js";
import { JSDOM } from "jsdom";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

const source = readScriptGroup("widgets");
let dom;
let widget;

beforeEach(() => {
    dom = new JSDOM("<!doctype html>", { runScripts: "outside-only", url: "https://example.com/" });
    dom.window.eval(`${source}\nwindow.markdown = widgetsLibrary.markdown();`);
    widget = dom.window.markdown;
});
afterEach(() => dom.window.close());

function render(source) {
    widget.setText(source);
    return widget;
}

describe("Markdown documents", () => {
    it("renders headings, paragraphs, line breaks and replaces previous content", () => {
        render(
            "# Title\r\n\r\nFirst line\rnext line  \nNew line\\\nLast\n\n## Second ##\n### Third\n#### Fourth\n##### Fifth\n###### Sixth"
        );
        expect(widget.querySelector("h1").textContent).toBe("Title");
        expect(widget.querySelector("h2").textContent).toBe("Second");
        expect(widget.querySelectorAll("h1,h2,h3,h4,h5,h6")).toHaveLength(6);
        expect(widget.querySelector("p").textContent).toBe("First line next lineNew lineLast");
        expect(widget.querySelectorAll("br")).toHaveLength(2);
        render("");
        expect(widget.childNodes).toHaveLength(0);
        render("plain text");
        expect(widget.innerHTML).toBe("<p>plain text</p>");
    });

    it("renders nested lists, start numbers, continuation text, quotes and separators", () => {
        render(
            "4. Four\n5. Five\n   continuation\n   - nested\n     - deep\n6. Six\n\n> Quote\n>\n> **Second** paragraph\n\n---\n***\n___"
        );
        expect(widget.querySelector("ol").getAttribute("start")).toBe("4");
        expect(widget.querySelectorAll("ol > li")).toHaveLength(3);
        expect(widget.querySelector("ol > li:nth-child(2) > p").textContent).toBe(
            "Five continuation"
        );
        expect(widget.querySelector("ol ul ul li").textContent).toBe("deep");
        expect(widget.querySelectorAll("blockquote p")).toHaveLength(2);
        expect(widget.querySelector("blockquote strong").textContent).toBe("Second");
        expect(widget.querySelectorAll("hr")).toHaveLength(3);
    });

    it("supports emphasis, nesting, escapes, code spans and fences", () => {
        render(
            "**bold with *italic***; *italic with **bold***; ***both***; __bold__; _italic_; ~~old~~; \\*literal\\*; account_name; `**code**`; ``a ` tick``\n\n```js\n<script>literal</script>\n```\n\n~~~\nunterminated"
        );
        expect(widget.querySelector("strong em").textContent).toBe("italic");
        expect(widget.querySelector("em strong").textContent).toBe("bold");
        expect(widget.querySelector("del").textContent).toBe("old");
        expect(widget.textContent).toContain("*literal*; account_name");
        expect(widget.querySelector("code").textContent).toBe("**code**");
        expect(widget.querySelectorAll("pre")).toHaveLength(2);
        expect(widget.querySelector("pre code").textContent).toBe("<script>literal</script>");
        expect(widget.querySelectorAll("script")).toHaveLength(0);
    });

    it("allows safe links, renders HTML and unsupported images literally", () => {
        render(
            "<img src=x onerror=alert(1)> <script>alert(1)</script>\n\n[web](https://example.com) [email](mailto:a@b.com) [phone](tel:+123) [relative](/policy) [anchor](#terms) [**bold**](../about) ![image](https://example.com/x.png)"
        );
        expect(widget.querySelectorAll("a")).toHaveLength(6);
        expect(widget.querySelector("a strong").textContent).toBe("bold");
        expect(widget.querySelectorAll("img,script")).toHaveLength(0);
        expect(widget.textContent).toContain("<img src=x onerror=alert(1)>");
        expect(widget.textContent).toContain("![image](https://example.com/x.png)");
    });

    it.each([
        "javascript:evil",
        "JaVaScRiPt:evil",
        "data:text/html,evil",
        "vbscript:evil",
        "file:///tmp/x",
        "java\tscript:evil",
        "java\nscript:evil",
        "javascript&#58;evil"
    ])("never activates dangerous or obfuscated URL %s", href => {
        render(`[bad](${href})`);
        for (const link of widget.querySelectorAll("a")) {
            expect(["https:", "http:", "mailto:", "tel:"]).toContain(link.protocol);
        }
        expect(widget.querySelectorAll("script,img,iframe")).toHaveLength(0);
    });

    it("preserves incomplete syntax and bounds deeply nested content", () => {
        render("Unclosed **bold, `code and [link](\n\n" + "> ".repeat(1000) + "deep");
        expect(widget.textContent).toContain("Unclosed **bold, `code and [link](");
        expect(widget.textContent).toContain("deep");
        expect(widget.querySelectorAll("blockquote").length).toBeLessThanOrEqual(32);
    });
});

function messageMode(quoteColor) {
    widget._setMarkdownPresentation(true, quoteColor);
}

describe("short-message Markdown", () => {
    it("opts in to underlines and visible single newlines without changing document mode", () => {
        const source = "__marks__\nline two **bold** *italic* ~~old~~ [web](/)";
        render(source);
        expect(widget.querySelector("strong").textContent).toBe("marks");
        expect(widget.querySelectorAll("br,u")).toHaveLength(0);

        messageMode();
        expect(widget.querySelector("u").textContent).toBe("marks");
        expect(widget.querySelector("strong").textContent).toBe("bold");
        expect(widget.querySelector("em").textContent).toBe("italic");
        expect(widget.querySelector("del").textContent).toBe("old");
        expect(widget.querySelector("a").getAttribute("href")).toBe("/");
        expect(widget.querySelectorAll("br")).toHaveLength(1);
        widget._setMarkdownPresentation(false);
        expect(widget.querySelectorAll("br,u")).toHaveLength(0);
    });

    it("quotes only a single > marker and leaves double > and code markers literal", () => {
        messageMode({ r: 11, g: 22, b: 33 });
        render(
            "> quoted\n> > nested\n>>123\n>>>456\n\\> escaped\n\n" +
                String.fromCharCode(96) +
                "__literal__ ||not hidden||" +
                String.fromCharCode(96) +
                "\n\n~~~\n> __a__ ||b||\n~~~"
        );
        expect(widget.style.getPropertyValue("--markdown-quote-color")).toBe("rgb(11,22,33)");
        expect(widget.querySelectorAll("blockquote")).toHaveLength(2);
        expect(widget.querySelector("blockquote blockquote").textContent).toBe("nested");
        expect(widget.textContent).toContain(">>123>>>456> escaped");
        expect(widget.querySelectorAll("a,button,u")).toHaveLength(0);
        expect(widget.querySelector("p code").textContent).toBe("__literal__ ||not hidden||");
        expect(widget.querySelector("pre code").textContent).toBe("> __a__ ||b||");
    });

    it("keeps unmatched and escaped markers and uses safe nodes in nested inline content", () => {
        messageMode();
        render(
            "__under **bold**__ ||__secret__ [inside](/)|| \\||escaped|| " +
                "[||inside a link label||](/page) <b>literal HTML</b> " +
                "[blocked](data:text/plain,hi) [bad](custom://example.org) ||unmatched"
        );
        expect(widget.querySelector("u strong").textContent).toBe("bold");
        expect(widget.querySelectorAll(".widgets-markdown-spoiler")).toHaveLength(1);
        const spoiler = widget.querySelector(".widgets-markdown-spoiler");
        expect(spoiler.querySelector("span u").textContent).toBe("secret");
        expect(spoiler.querySelector("span a").getAttribute("href")).toBe("/");
        expect(widget.querySelector('a[href="/page"] button')).toBeNull();
        expect(widget.querySelectorAll("a")).toHaveLength(2);
        expect(widget.querySelectorAll("b,script,img")).toHaveLength(0);
        expect(widget.textContent).toContain("||escaped||");
        expect(widget.textContent).toContain("<b>literal HTML</b>");
        expect(widget.textContent).toContain("||unmatched");
    });

    it("toggles a native disclosure and resets it on replacement, but not on color updates", () => {
        messageMode();
        render("||old secret||");
        const control = widget.querySelector("button");
        const body = widget.querySelector('[id="' + control.getAttribute("aria-controls") + '"]');
        expect(control.type).toBe("button");
        expect(control.getAttribute("aria-expanded")).toBe("false");
        expect(body.hidden).toBe(true);
        control.click();
        expect(control.getAttribute("aria-expanded")).toBe("true");
        expect(body.hidden).toBe(false);
        messageMode({ r: 20, g: 30, b: 40 });
        expect(body.hidden).toBe(false);
        expect(widget.querySelector("button")).toBe(control);
        control.click();
        expect(body.hidden).toBe(true);
        control.click();
        render("||old secret||");
        expect(widget.querySelector("button").getAttribute("aria-expanded")).toBe("false");
        expect(widget.querySelector("span[hidden]").textContent).toBe("old secret");
        render("||new secret||");
        expect(widget.textContent).not.toContain("old secret");
        expect(widget.querySelector("span[hidden]").textContent).toBe("new secret");
    });
});
