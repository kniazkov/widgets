/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Page;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.common.Color;
import com.kniazkov.widgets.model.StringModel;
import com.kniazkov.widgets.view.Button;
import com.kniazkov.widgets.view.Markdown;
import com.kniazkov.widgets.view.MarkdownStyle;
import com.kniazkov.widgets.view.RootWidget;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextArea;
import com.kniazkov.widgets.view.TextWidget;

/**
 * Live Markdown editor demonstrating the supported subset and reactive typography.
 * Run this class and open http://localhost:8000. The sample is not a legal document.
 */
public final class MarkdownExample {
    /**
     * Sample source covering every supported formatting construct.
     */
    private static final String DOCUMENT = """
        # Sample store policy
        This is a **demonstration**, not a legal document. Markdown uses an ordinary
        string model shared with the editor above.

        ## 1. Ordering
        Read the *description* and __price__ before placing an order.
        You can combine ***bold and italic*** and use ~~obsolete wording~~.

        1. Select an item.
        2. Confirm your details.
           - Name and telephone number
           - Delivery address
             - City
             - Street and building
        3. Wait for confirmation.

        ### 1.1. Delivery
        Delivery is arranged individually. A single newline
        continues the same paragraph.

        A new blank line begins another paragraph. Two trailing spaces or a backslash
        can force a line break:
        First line\\
        Second line

        #### Collection
        Contact the store before visiting.

        ##### Packaging
        Items are packed carefully.

        ###### Reminder
        Keep the order confirmation.

        > **Please note:** these are example terms.
        >
        > Quotes can contain paragraphs and lists:
        > - Contact support if you have questions.

        ---

        ## 2. Contact and technical notation
        [Website](https://example.com), [email](mailto:info@example.com),
        [telephone](tel:+70000000000), [relative link](/).

        Inline code: `order_id`, or double backticks: ``a ` character``.
        Escaped punctuation: \\*literal asterisks\\* and account_name.

        ```text
        order_id = 123
        <b>This is literal text, not HTML.</b>
        ```

        ~~~
        Tilde fences are supported too.
        ~~~

        HTML such as <script>alert('example')</script> is displayed literally.
        Images, tables, tasks, reference links and footnotes are not supported.
        """;

    /**
     * A short message using the opt-in syntax.
     */
    private static final String MESSAGE = """
        __Underlined__, **bold**, *italic*, and ~~struck text~~.
        A single newline remains visible.

        > This is a colored quotation.
        >>123 stays text, not a quotation or link.

        ||Hidden **detail**|| and a [safe link](/).

        Inline code: `__literal__ ||literal||`.
        ```text
        > **unformatted** ||value||
        ```
        """;

    /**
     * Prevents construction of this example entry point.
     */
    private MarkdownExample() {
    }

    /**
     * Starts the example server.
     *
     * @param args unused arguments
     */
    public static void main(final String[] args) {
        Server.start(new Application(page()), new Options.Builder().build());
    }

    /**
     * @return runnable example demonstrating both sets of Markdown rules
     */
    public static Page page() {
        return (root, context) -> {
            final StringModel source = new StringModel(DOCUMENT);
            final MarkdownStyle style = Markdown.getDefaultStyle().derive();
            style.setFontFace(() -> "Georgia, serif");
            style.setFontSize("18px");
            style.setPadding(16);
            final Markdown document = new Markdown(style, source);
            document.setAccessibleName("Document preview");
            final TextArea editor = new TextArea();
            editor.setTextModel(source);
            editor.setAccessibleName("Document source");
            editor.setWidth(280);
            editor.setHeight(260);
            final Button smaller = new Button("16px");
            final Button larger = new Button("22px");
            final Button font = new Button("Sans serif");
            final Button reset = new Button("Reset document");
            smaller.onClick(event -> style.setFontSize("16px"));
            larger.onClick(event -> style.setFontSize("22px"));
            font.onClick(event -> style.setFontFace(() -> "Arial, sans-serif"));
            reset.onClick(event -> source.setData(DOCUMENT));
            root.add(new Section(new TextWidget("Document mode")));
            root.add(new Section(editor));
            root.add(new Section(smaller, larger, font, reset));
            root.add(document);
            addShortMessage(root);
        };
    }

    /**
     * Adds a live short-message preview and visible model-replacement controls.
     *
     * @param root example page
     */
    private static void addShortMessage(final RootWidget root) {
        final StringModel source = new StringModel(MESSAGE);
        final Markdown message = new Markdown(source);
        message.setAccessibleName("Short message preview");
        message.setMode(Markdown.Mode.SHORT_MESSAGE);
        message.setQuoteColor(Color.GREEN);
        final TextArea editor = new TextArea();
        editor.setTextModel(source);
        editor.setAccessibleName("Short message source");
        editor.setWidth(280);
        editor.setHeight(120);
        final Button newModel = new Button("Replace short message");
        newModel.onClick(event -> replaceMessage(editor, message, "||Fresh answer||"));
        final Button sameText = new Button("Replace model with identical text");
        sameText.onClick(event -> replaceMessage(editor, message, message.getText()));
        root.add(new Section(new TextWidget("Short message mode")));
        root.add(new Section(editor));
        root.add(new Section(newModel, sameText));
        root.add(message);
    }

    /**
     * @param editor source editor
     * @param message preview
     * @param text replacement source
     */
    private static void replaceMessage(final TextArea editor, final Markdown message,
            final String text) {
        final StringModel incoming = new StringModel(text);
        editor.setTextModel(incoming);
        message.setTextModel(incoming);
    }
}
