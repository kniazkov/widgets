/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Page;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.client.EditSelection;
import com.kniazkov.widgets.client.Focus;
import com.kniazkov.widgets.client.OpenPageInNewTab;
import com.kniazkov.widgets.client.ScrollIntoView;
import com.kniazkov.widgets.client.SelectText;
import com.kniazkov.widgets.view.Button;
import com.kniazkov.widgets.view.Form;
import com.kniazkov.widgets.view.FormField;
import com.kniazkov.widgets.common.Color;
import com.kniazkov.widgets.view.InputField;
import com.kniazkov.widgets.view.Link;
import com.kniazkov.widgets.view.RootWidget;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextArea;
import com.kniazkov.widgets.view.TextWidget;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Integration example for local interaction, IME and delayed server normalization.
 * Uses existing widgets only; no new visual component is introduced.
 */
public final class LocalActions {
    /**
     * Static example entry point.
     */
    private LocalActions() {
    }

    /**
     * @return a fresh page demonstrating the local-action contract
     */
    public static Page page() {
        return (root, context) -> {
            final InputField editor = new InputField("abcdef");
            editor.setAccessibleName("IME editor");
            editor.setInputDebounce(200);
            final TextWidget status = new TextWidget("Committed edits: 0");
            final AtomicInteger edits = new AtomicInteger();
            editor.onTextInput(text -> {
                status.setText("Committed edits: " + edits.incrementAndGet());
                editor.setText(text.toUpperCase(Locale.ROOT));
            });
            final TextWidget result = new TextWidget("No business command");
            editor.onEnter(event -> result.setText("Submitted: " + editor.getText()));
            final Button focus = new Button("Local focus and rejected command");
            focus.onClickOnClient(new Focus(editor));
            focus.onClick(event -> result.setText("Business command rejected"));
            final Button select = new Button("Select characters 1 to 4");
            select.onClickOnClient(new SelectText(editor, 1, 4));
            final Button scroll = new Button("Scroll to editor");
            scroll.onClickOnClient(new ScrollIntoView(editor));
            final Button open = new Button("Open example in new tab");
            open.onClickOnClient(new OpenPageInNewTab("/local-actions"));
            root.add(new Section(new TextWidget("Local actions and IME")));
            root.add(new Section(editor));
            root.add(new Section(focus, select, scroll, open));
            root.add(new Section(status, result));
            addFormattingForm(root);
            root.add(new Section(new Link("Open first page target", "/page-scroll?target=first")));
            root.add(new Section(new Link("Open second page target",
                "/page-scroll?target=second")));
        };
    }

    /**
     * Demonstrates formatting unflushed text before normal form submission.
     *
     * @param root owning page
     */
    private static void addFormattingForm(final RootWidget root) {
        final TextArea editor = new TextArea();
        editor.setInputDebounce(1500);
        final FormField field = new FormField("draft", "Formatting editor", editor);
        field.setMaxLength(128);
        final Button insert = new Button("Insert star");
        insert.onClickOnClient(EditSelection.insert(editor, "★", true));
        final Button wrap = new Button("Wrap in bold markers");
        wrap.onClickOnClient(EditSelection.wrap(editor, "**", "**", true));
        final Button quote = new Button("Quote selected lines");
        quote.onClickOnClient(EditSelection.prefixLines(editor, "> ", true));
        field.add(new Section(insert, wrap, quote));

        final AtomicInteger edits = new AtomicInteger();
        final TextWidget committed = new TextWidget("Committed formatting edits: 0");
        editor.onTextInput(text -> {
            committed.setText("Committed formatting edits: " + edits.incrementAndGet());
        });
        final TextWidget submitted = new TextWidget("No formatted draft submitted");
        final Form form = new Form("Local formatting", "Submit formatted draft");
        form.addField(field);
        form.onSubmit(values -> {
            submitted.setText("Submitted formatted: " + values.get("draft"));
            return CompletableFuture.completedFuture(Form.Result.success());
        });
        root.add(form);
        root.add(new Section(committed, submitted));
    }

    /**
     * @return a long page demonstrating an initial anchor and later Java scroll requests
     */
    public static Page scrollPage() {
        return (root, context) -> {
            final TextWidget first = new TextWidget("First page target");
            final TextWidget second = new TextWidget("Second page target");
            final Button scroll = new Button("Highlight second target");
            scroll.onClick(event -> root.scrollIntoView(second, true));
            final Button local = new Button("Scroll to second locally");
            local.onClickOnClient(new ScrollIntoView(second));
            root.add(new Section(new Link("Back to local actions", "/local-actions"), scroll,
                local));
            addScrollRows(root);
            root.add(new Section(first));
            if ("first".equals(context.parameters.get("target"))) {
                root.scrollIntoView(first, true);
            }
            addScrollRows(root);
            final Button recolor = new Button("Change second target color");
            recolor.onClick(event -> second.setColor(new Color(110, 42, 154)));
            root.add(new Section(second, recolor));
            if ("second".equals(context.parameters.get("target"))) {
                root.scrollIntoView(second, true);
            }
            addScrollRows(root);
        };
    }

    /**
     * Provides enough ordinary content to exercise multiple snapshot batches.
     * @param root owning page
     */
    private static void addScrollRows(final RootWidget root) {
        for (int index = 0; index < 80; index++) {
            root.add(new Section(new TextWidget("Example message " + (index + 1))));
        }
    }

    /**
     * Starts the standalone integration example.
     * @param args unused arguments
     */
    public static void main(final String[] args) {
        final Application application = new Application(page());
        application.addPage("local-actions", page());
        application.addPage("page-scroll", scrollPage());
        Server.start(application, new Options.Builder().build());
    }
}
