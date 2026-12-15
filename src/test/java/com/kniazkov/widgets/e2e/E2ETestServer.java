/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.e2e;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.view.TreeView;
import com.kniazkov.widgets.view.SplitPane;
import com.kniazkov.widgets.model.IntegerModel;
import com.kniazkov.widgets.model.IntegerToStringModel;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Page;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.base.StaticSource;
import com.kniazkov.widgets.common.Listener;
import com.kniazkov.widgets.controller.KeyboardEvent;
import com.kniazkov.widgets.images.ImageDecodeLimits;
import com.kniazkov.widgets.images.ImageLoader;
import com.kniazkov.widgets.view.ImageWidget;
import com.kniazkov.widgets.view.InlineBlock;
import com.kniazkov.widgets.view.SortableSection;
import com.kniazkov.widgets.view.ZoomDecorator;
import com.kniazkov.widgets.view.Button;
import com.kniazkov.widgets.view.CheckBoxWithText;
import com.kniazkov.widgets.view.RadioButtonWithText;
import com.kniazkov.widgets.view.Carousel;
import com.kniazkov.widgets.view.FileLoader;
import com.kniazkov.widgets.view.InputField;
import com.kniazkov.widgets.view.PasswordInput;
import com.kniazkov.widgets.view.TextArea;
import com.kniazkov.widgets.view.DropDownList;
import com.kniazkov.widgets.view.SuggestionField;
import com.kniazkov.widgets.model.Model;
import com.kniazkov.widgets.model.StringModel;
import java.util.List;
import java.util.ArrayList;
import com.kniazkov.widgets.view.Markdown;
import com.kniazkov.widgets.view.Link;
import com.kniazkov.widgets.view.MessagePopup;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextWidget;
import java.net.InetAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;

/**
 * Test-only application used by the Playwright end-to-end suite.
 */
public final class E2ETestServer {
    /**
     * Prevents construction of the static test entry point.
     */
    private E2ETestServer() {
        /*
         * Static entry point only.
         */
    }

    /**
     * Starts the test application on the port supplied by the cross-platform Node runner.
     *
     * @param args a single HTTP port argument
     */
    public static void main(final String[] args) throws java.io.IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Expected one HTTP port argument");
        }

        final Page page = (root, context) -> {
            final Section content = new Section();
            final TextWidget status = new TextWidget("Waiting for browser event");
            final Button button = new Button("Run full chain");
            final FileLoader loader = new FileLoader("Upload binary files");
            final Button popupLauncher = new Button("Show modal message");
            final Carousel carousel = new Carousel(
                "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' "
                    + "width='300' height='180'%3E%3Crect width='100%25' height='100%25' "
                    + "fill='red'/%3E%3C/svg%3E",
                "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' "
                    + "width='300' height='180'%3E%3Crect width='100%25' height='100%25' "
                    + "fill='blue'/%3E%3C/svg%3E"
            );
            carousel.setWidth(300);
            carousel.setHeight(180);
            loader.setMultipleInputFlag(true);

            button.onClick(event -> status.setText("Java handled the click"));
            popupLauncher.onClick(event -> {
                final Button cancel = new Button("Cancel");
                final Button close = new Button("Close modal message");
                final MessagePopup popup = new MessagePopup(
                    "Modal message", cancel, close
                );
                cancel.onClick(cancelEvent -> popup.remove());
                close.onClick(closeEvent -> popup.remove());
                root.add(popup);
            });
            carousel.onSelect(index -> status.setText("Carousel selected " + index));
            loader.onSelect(descriptor -> {
                final TextWidget upload = new TextWidget(
                    "Selected " + descriptor.getName() + " 0%"
                );
                final var progressModel = descriptor.getLoadingPercentageModel();
                /*
                 * The model holds listeners weakly; the fixture owns this one until completion
                 * or cancellation so GC cannot hide progress from the browser.
                 */
                final Listener<Integer> progress = percent -> upload.setText(
                    "Selected " + descriptor.getName() + " " + percent + "%"
                );
                progressModel.addListener(progress);
                descriptor.onLoad(file -> {
                    final String digest = sha256(file.getContent());
                    descriptor.executeOnRoot(() -> {
                        progressModel.removeListener(progress);
                        upload.setText("Loaded " + file.getName() + " 100% " + digest);
                    });
                });
                final Button cancelUpload = new Button("Cancel " + descriptor.getName());
                cancelUpload.onClick(event -> {
                    progressModel.removeListener(progress);
                    descriptor.cancel();
                    upload.setText("Cancelled " + descriptor.getName());
                });
                content.add(upload);
                content.add(cancelUpload);
            });
            content.add(status);
            content.add(button);
            content.add(loader);
            content.add(popupLauncher);
            final Button dismissLauncher = new Button("Show dismissible modal");
            dismissLauncher.onClick(event -> {
                final Button toggle = new Button("Toggle outside closing");
                final MessagePopup popup = new MessagePopup("Dismissible modal", toggle);
                popup.setCloseOnOutsideClick(true);
                toggle.onClick(click -> popup.setCloseOnOutsideClick(
                    !popup.isCloseOnOutsideClick()
                ));
                root.add(popup);
            });
            content.add(dismissLauncher);
            content.add(carousel);
            root.add(content);
        };

        final StaticSource images = StaticSource.classpath("/cache-images", E2ETestServer.class,
            "/static-test");
        final String logoUrl = images.versionedUrl("logo.svg");
        final Options options = new Options.Builder()
            .setPort(Integer.parseInt(args[0]))
            .setBindAddress(InetAddress.getLoopbackAddress())
            .addStaticSource(images)
            .build();
        final Application application = new Application(page);
        application.addPage("public-catalog",
            new com.kniazkov.widgets.example.PublicCatalog(false));
        application.addPage("public-terms",
            new com.kniazkov.widgets.example.PublicCatalog(true));
        application.addPage("private-static-test", (root, context) -> {
            root.add(new Section(new TextWidget("Private UI requires interactive authorization")));
        });
        addKeyboardShortcutsPage(application);
        final com.kniazkov.widgets.model.StringModel pollingValue =
            new com.kniazkov.widgets.model.StringModel("Initial polling value");
        final java.util.concurrent.atomic.AtomicInteger pollingChanges =
            new java.util.concurrent.atomic.AtomicInteger();
        final Page pollingPage = (root, context) -> {
            final TextWidget value = new TextWidget(TextWidget.getDefaultStyle(), pollingValue);
            final Button change = new Button("Change shared polling value");
            change.onClick(event -> pollingValue.setData(
                "Updated polling value " + pollingChanges.incrementAndGet()));
            root.add(new Section(value, change, new Link("Next polling page", "/polling-next")));
        };
        application.addPage("polling", pollingPage);
        application.addPage("polling-next", pollingPage);
        application.addPage("local-actions", com.kniazkov.widgets.example.LocalActions.page());
        application.addPage("page-scroll", com.kniazkov.widgets.example.LocalActions.scrollPage());
        com.kniazkov.widgets.example.PageTailExample.install(application,
            new com.kniazkov.widgets.db.persistence.NoPersistence());
        application.addPage("anchored-lifecycle", (root, context) -> {
            final Button anchor = new Button("Lifecycle actions");
            final TextWidget result = new TextWidget("No actions");
            final com.kniazkov.widgets.view.Menu menu = new com.kniazkov.widgets.view.Menu(
                anchor, "Lifecycle menu", List.of(new com.kniazkov.widgets.view.Menu.Item(
                    "run", "Run action", true, () -> result.setText("Action completed"))));
            final com.kniazkov.widgets.view.Panel container =
                new com.kniazkov.widgets.view.Panel(new Section(anchor), menu);
            final Button hide = new Button("Hide container");
            hide.onClick(event -> container.hide());
            final Button show = new Button("Show container");
            show.onClick(event -> container.show());
            root.add(new Section(hide, show, result));
            root.add(container);
        });
        application.addPage("split-lifecycle", (root, context) -> {
            final IntegerModel position = new IntegerModel(40);
            final InputField field = new InputField();
            final var pane = new SplitPane(SplitPane.Axis.HORIZONTAL, "Divider", 15, 85,
                position, new Section(field), new Section(new TextWidget("Preview")));
            final Button reset = new Button("Reset");
            reset.onClick(event -> position.setData(60));
            final Button remove = new Button("Remove");
            remove.onClick(event -> pane.dispose());
            final TextWidget report = new TextWidget();
            report.setTextModel(new IntegerToStringModel(position));
            root.add(pane);
            root.add(new Section(reset, remove, report));
        });
        application.addPage("tree-race", (root, context) -> {
            final var requests = new ArrayList<CompletableFuture<List<TreeView.Node>>>();
            final var tree = new TreeView(List.of(
                new TreeView.Node("root", "Root", true)), key -> {
                    final var future = new CompletableFuture<List<TreeView.Node>>();
                    requests.add(future);
                    return future;
                }, new TreeView.Messages("Loading", "Empty", "Error"));
            final Button finish = new Button("Finish both");
            finish.onClick(event -> {
                if (requests.size() == 2) {
                    requests.getLast().complete(List.of(
                        new TreeView.Node("new", "Current", false)));
                    requests.getFirst().complete(List.of(
                        new TreeView.Node("old", "Stale", false)));
                }
            });
            root.add(tree);
            root.add(new Section(finish));
        });
        application.addPage("all-widgets", com.kniazkov.widgets.example.AllWidgets.galleryPage());
        application.addPage("connection-recovery", (root, context) -> {
            final TextWidget count = new TextWidget("Accepted actions: 0");
            final var actions = new java.util.concurrent.atomic.AtomicInteger();
            final Button change = new Button("Count recovery action");
            change.onClick(event -> count.setText(
                "Accepted actions: " + actions.incrementAndGet()
            ));
            final Button delayed = new Button("Count delayed recovery action");
            delayed.onClick(event -> {
                count.setText("Accepted actions: " + actions.incrementAndGet());
                try {
                    /*
                     * The browser must time out while a real server reply is pending.
                     */
                    Thread.sleep(11000L);
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            final InputField draft = new InputField("Editable recovery draft");
            root.add(new Section(new TextWidget("Connection recovery fixture")));
            root.add(new Section(draft, change, count));
            root.add(new Section(delayed));
            root.add(new Section(new Link("Open recovery catalog", "/catalog")));
        });
        final Page securityPage = (root, context) -> {
            final var session = context.browserSession;
            final var count = new java.util.concurrent.atomic.AtomicInteger();
            final TextWidget status = new TextWidget("Private counter: 0");
            final Button change = new Button("Change private counter");
            change.onClick(event -> status.setText("Private counter: " + count.incrementAndGet()));
            final Button revoke = new Button("Revoke browser session");
            revoke.onClick(event -> session.revoke());
            root.add(new Section(new TextWidget("Transport session: " + session.getId())));
            root.add(new Section(status, change, revoke));
            root.add(new Section(new Link("Next private page", "/channel-security-next")));
        };
        final java.util.Map<java.util.UUID, java.util.concurrent.atomic.AtomicInteger> ackCounts =
            new java.util.concurrent.ConcurrentHashMap<>();
        application.addPage("event-ack", (root, context) -> {
            final var count = ackCounts.computeIfAbsent(context.tabContext.getId(),
                id -> new java.util.concurrent.atomic.AtomicInteger());
            final TextWidget status = new TextWidget("Accepted actions: " + count.get());
            final Button action = new Button("Count action");
            action.onClick(event -> status.setText("Accepted actions: " + count.incrementAndGet()));
            final Button remove = new Button("Remove action");
            remove.onClick(event -> remove.remove());
            root.add(new Section(status, action, remove));
        });
        application.addPage("live-event-targets", (root, context) -> {
            final var count = new java.util.concurrent.atomic.AtomicInteger();
            final TextWidget status = new TextWidget("Tree actions: 0");
            final Button hold = new Button("Hold response");
            hold.onClick(event -> { });
            final Button old = new Button("Old target");
            old.onClick(event -> status.setText("Tree actions: " + count.addAndGet(100)));
            final Button replacement = new Button("New target");
            replacement.onClick(event -> status.setText("Tree actions: " + count.addAndGet(10)));
            final Section holder = new Section(old);
            final Button replace = new Button("Replace tree");
            replace.onClick(event -> {
                holder.removeAll();
                holder.add(replacement);
            });
            final Button following = new Button("Following action");
            following.onClick(event -> status.setText("Tree actions: " + count.incrementAndGet()));
            root.add(new Section(status, hold, replace, following));
            root.add(holder);
        });
        application.addPage("event-validation", (root, context) -> {
            final TextWidget status = new TextWidget("Accepted clicks: 0");
            final var count = new java.util.concurrent.atomic.AtomicInteger();
            final Button action = new Button("Guarded action");
            action.disable();
            action.onClick(event -> status.setText("Accepted clicks: " + count.incrementAndGet()));
            final Button enable = new Button("Enable guarded action");
            enable.onClick(event -> action.enable());
            final InputField input = new InputField("initial input");
            final TextWidget echo = new TextWidget("Echo: initial input");
            input.onTextInput(value -> echo.setText("Echo: " + value));
            final DropDownList select = new DropDownList("First", "Second");
            final TextWidget selection = new TextWidget("Selected: -1");
            select.onSelect(value -> selection.setText("Selected: " + value));
            root.add(new Section(status, action, enable, input, echo, select, selection));
        });
        application.addPage("channel-security", securityPage);
        application.addPage("channel-security-next", securityPage);
        final java.util.Set<java.util.UUID> modes =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
        final Page tabPage = (root, context) -> {
            final var tab = context.tabContext;
            final TextWidget mode = new TextWidget(modes.contains(tab.getId())
                ? "Mode: operator" : "Mode: normal");
            final Button enter = new Button("Enter tab mode");
            enter.onClick(event -> {
                modes.add(tab.getId());
                mode.setText("Mode: operator");
            });
            final Button exit = new Button("Revoke tab mode");
            exit.onClick(event -> {
                modes.remove(tab.getId());
                tab.revoke();
            });
            root.add(new Section(new TextWidget("Tab: " + tab.getId())));
            root.add(new Section(new TextWidget("Browser: " + context.browserId)));
            root.add(new Section(mode, enter, exit));
            root.add(new Section(new Link("Next tab page", "/tab-context-next")));
        };
        addImageProcessingPage(application);
        addApplicationLifecyclePages(application);
        application.addPage("widget-lifecycle", WidgetLifecyclePage.create());
        application.addPage("widget-reparenting", WidgetReparentingPage.create());
        application.addPage("update-stream", UpdateStreamPage.create());
        application.addPage("countdown",
            com.kniazkov.widgets.example.CountdownExample.createPage("/countdown-next"));
        application.addPage("countdown-next",
            com.kniazkov.widgets.example.CountdownExample.createPage("/countdown"));
        application.addPage("tab-context", tabPage);
        application.addPage("tab-context-next", tabPage);
        application.addPage("markdown-messages",
            com.kniazkov.widgets.example.MarkdownExample.page());
        application.addPage("markdown", (root, context) -> {
            final StringModel source = new StringModel("# Terms\n\nRead **carefully**.");
            final Markdown document = new Markdown(source);
            final TextArea editor = new TextArea();
            editor.setTextModel(source);
            editor.setWidth(280);
            final Button update = new Button("Update document");
            update.onClick(event -> {
                source.setData("## Updated terms\n\n1. First\n2. Second");
                document.setFontSize("20px");
                document.setFontFace(() -> "Georgia, serif");
            });
            root.add(new Section(editor, update));
            root.add(document);
        });
        application.addPage("labeled-choices", (root, context) -> {
            final CheckBoxWithText box = new CheckBoxWithText("Receive news");
            final RadioButtonWithText first = new RadioButtonWithText("Delivery");
            final RadioButtonWithText second = new RadioButtonWithText("Pickup");
            final RadioButtonWithText unavailable = new RadioButtonWithText("Unavailable option");
            unavailable.disable();
            first.check();
            new com.kniazkov.widgets.view.RadioGroup(
                first.getRadioButton(), unavailable.getRadioButton(), second.getRadioButton());
            final com.kniazkov.widgets.model.BooleanModel disabled =
                new com.kniazkov.widgets.model.BooleanModel(false);
            box.setDisabledStateModel(disabled);
            first.setDisabledStateModel(disabled);
            second.setDisabledStateModel(disabled);
            root.add(new Section(box));
            root.add(new Section(first));
            root.add(new Section(unavailable));
            root.add(new Section(second));
            final Button toggle = new Button("Toggle disabled");
            toggle.onClick(event -> disabled.setData(!disabled.getData()));
            root.add(new Section(toggle));
        });
        application.addPage("form-controls", (root, context) -> {
            root.add(new Section(new InputField(), new PasswordInput(), new TextArea(),
                new SuggestionField("Suggestion"), new DropDownList("Option")));
            final InputField large = new InputField();
            large.setFontSize("20px");
            root.add(new Section(large));
            final TextWidget status = new TextWidget("Clicks: 0");
            final java.util.concurrent.atomic.AtomicInteger clicks =
                new java.util.concurrent.atomic.AtomicInteger();
            final Button button = new Button("Tap twice");
            button.onClick(event -> status.setText("Clicks: " + clicks.incrementAndGet()));
            root.add(new Section(button, status, new FileLoader("Choose file")));
        });
        application.addPage("suggestions", (root, context) -> {
            final StringModel fittings = new StringModel("Латунь с родиевым покрытием");
            final List<Model<String>> history = new ArrayList<>(List.of(
                fittings, new StringModel("Серебро"), new StringModel("Золото")
            ));
            final SuggestionField first = new SuggestionField(history);
            final SuggestionField next = new SuggestionField(history);
            final Button rename = new Button("Rename source value");
            rename.onClick(event -> fittings.setData("Родированная латунь"));
            final TextWidget current = new TextWidget();
            first.onTextInput(text -> current.setText("Value: " + text));
            final Button save = new Button("Save value");
            save.onClick(event -> {
                history.add(new StringModel(first.getText()));
                first.setSuggestionModels(history);
                next.setSuggestionModels(history);
            });
            root.add(new Section(first));
            root.add(new Section(save, rename, current));
            root.add(new Section(next));
            final SuggestionField colors = new SuggestionField("Black", "White", "Blue");
            colors.setSuggestionSeparatorModel(new StringModel(","));
            final TextWidget colorValue = new TextWidget();
            colors.onTextInput(text -> colorValue.setText("Colors: " + text));
            root.add(new Section(colors, colorValue));
        });
        application.addPage("image-cache", (root, context) -> {
            final Section container = new Section();
            final Runnable show = () -> {
                container.removeAll();
                final ImageWidget image = new ImageWidget(logoUrl);
                image.setIntrinsicSize(350, 100);
                image.setMaxWidth(200);
                image.setMaxHeight(80);
                container.add(image);
            };
            final Button recreate = new Button("Recreate logo");
            recreate.onClick(event -> show.run());
            root.add(new Section(recreate));
            root.add(container);
            root.add(new Section(new TextWidget("Below logo")));
            show.run();
        });
        application.addPage("catalog", (root, context) -> {
            final Section header = new Section();
            header.add(new InputField());
            final Link product = new Link("Open product");
            product.setHref("/product?id=42");
            header.add(product);
            final Button navigate = new Button("Navigate from Java");
            navigate.onClick(event -> root.goToPage("/product?id=43"));
            header.add(navigate);
            root.add(header);
            for (int index = 0; index < 80; index++) {
                final Section row = new Section();
                row.setTopPadding(20);
                row.setBottomPadding(20);
                row.add(new TextWidget("Catalog row " + index));
                root.add(row);
            }
        });
        application.addPage("product", (root, context) -> {
            final Section content = new Section();
            content.add(new TextWidget("Product " + context.parameters.get("id")));
            final Button replace = new Button("Finish form");
            replace.onClick(event -> root.goToPage("/product?id=44", true));
            content.add(replace);
            final Button clear = new Button("Clear cached pages");
            clear.onClick(event -> root.clearPageCache());
            content.add(clear);
            root.add(content);
        });
        application.addPage("fitted-zoom", (root, context) -> {
            final int width = Integer.parseInt(context.parameters.getOrDefault("width", "2400"));
            final int height = Integer.parseInt(context.parameters.getOrDefault("height", "1200"));
            final com.kniazkov.widgets.view.ImageWidget image =
                new com.kniazkov.widgets.view.ImageWidget(
                    "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='"
                        + width + "' height='" + height + "'%3E%3Crect width='100%25' "
                        + "height='100%25' fill='navy'/%3E%3C/svg%3E"
                );
            final ZoomDecorator zoom = new ZoomDecorator(image);
            zoom.setWidth(() -> "min(100vw, 100dvh)");
            zoom.setHeight(() -> "min(100vw, 100dvh)");
            zoom.setFitContent(true);
            final com.kniazkov.widgets.view.ModalPopup popup =
                new com.kniazkov.widgets.view.ModalPopup(new Section(zoom));
            popup.setWidth(() -> "min(100vw, 100dvh)");
            popup.setHeight(() -> "min(100vw, 100dvh)");
            popup.setPadding(0);
            popup.setBorderWidth(0);
            popup.setCloseOnOutsideClick(true);
            root.add(popup);
        });
        application.addPage("gestures", (root, context) -> {
            final SortableSection sortable = new SortableSection();
            final TextWidget orderStatus = new TextWidget("No reorder yet");
            for (int index = 1; index <= 3; index++) {
                final InlineBlock card = new InlineBlock(
                    new Section(new TextWidget("Sort card " + index))
                );
                card.setWidth(100);
                card.setHeight(80);
                card.setMargin(4);
                sortable.add(card);
            }
            sortable.onReorder(order -> orderStatus.setText("First: "
                + ((TextWidget) ((Section) ((InlineBlock) order.get(0)).getChild(0))
                    .getChild(0)).getText()));
            final Button slowSorting = new Button("Slow sorting");
            slowSorting.onClick(event -> sortable.getAnimationDurationModel().setData(600));
            final Button instantSorting = new Button("Instant sorting");
            instantSorting.onClick(event -> sortable.getAnimationDurationModel().setData(0));
            root.add(new Section(slowSorting, instantSorting));
            root.add(sortable);
            root.add(new Section(orderStatus));
            final TextWidget clicks = new TextWidget("Zoom clicks: 0");
            final java.util.concurrent.atomic.AtomicInteger count =
                new java.util.concurrent.atomic.AtomicInteger();
            final Button nested = new Button("Zoom child button");
            nested.onClick(event -> clicks.setText("Zoom clicks: " + count.incrementAndGet()));
            final InlineBlock content = new InlineBlock(new Section(nested));
            content.setWidth(300);
            content.setHeight(200);
            final ZoomDecorator zoom = new ZoomDecorator(content);
            zoom.setWidth(300);
            zoom.setHeight(200);
            final Button reset = new Button("Reset viewport");
            reset.onClick(event -> zoom.resetZoom());
            root.add(new Section(zoom));
            final Button limit = new Button("Limit zoom to 2x");
            limit.onClick(event -> zoom.getMaxScaleModel().setData(2.0));
            root.add(new Section(reset, limit, clicks));
        });
        Server.start(application, options);
    }

    /**
     * Test-only ordinary image decoder under a deliberately low quota.
     *
     * @param application test application
     */
    private static void addImageProcessingPage(final Application application) {
        final var limits = new ImageDecodeLimits(4096, 12, 144, 4096);
        application.addPage("static-image-output",
            com.kniazkov.widgets.example.StaticImageProcessingExample.page());
        application.addPage("bounded-image-processing", (root, context) -> {
            final FileLoader loader = new FileLoader("Choose image sample");
            final TextWidget status = new TextWidget("No image selected");
            final TextWidget progress = new TextWidget("Upload progress 0%");
            loader.onSelect(descriptor -> {
                final var model = descriptor.getLoadingPercentageModel();
                final Listener<Integer> listener = count -> progress.setText(
                    "Upload progress " + count + "%");
                status.setText("Processing " + descriptor.getName());
                progress.setText("Upload progress 0%");
                model.addListener(listener);
                descriptor.onLoad(file -> {
                    String outcome;
                    try {
                        final var image = ImageLoader.load(file.getType(), file.getContent(),
                            limits);
                        outcome = "Decoded " + image.getWidth() + " x " + image.getHeight();
                    } catch (final java.io.IOException invalid) {
                        outcome = "Image rejected by decoder policy";
                    }
                    final String message = outcome;
                    descriptor.executeOnRoot(() -> {
                        model.removeListener(listener);
                        status.setText(message);
                    });
                });
            });
            root.add(new Section(loader, progress, status));
        });
    }

    /**
     * Registers a pair of pages for testing terminal client cleanup over the live browser.
     *
     * @param application test application
     */
    private static void addApplicationLifecyclePages(final Application application) {
        final var opened = new java.util.concurrent.atomic.AtomicInteger();
        final var closed = new java.util.concurrent.atomic.AtomicInteger();
        application.addPage("application-lifecycle", (root, context) -> {
            final Link next = new Link("Open lifecycle monitor");
            next.setHref("/application-lifecycle-monitor");
            final InputField draft = new InputField();
            draft.setAccessibleName("Page draft");
            root.add(new Section(new TextWidget("Opened page " + opened.incrementAndGet()),
                draft, next));
            root.onClose(closed::incrementAndGet);
        });
        application.addPage("application-lifecycle-monitor", (root, context) -> {
            final Button clear = new Button("Release cached pages");
            clear.onClick(event -> root.clearPageCache());
            final Button read = new Button("Read cleanup count");
            final TextWidget status = new TextWidget("Cleanup count not read");
            read.onClick(event -> status.setText("Closed pages " + closed.get()));
            root.add(new Section(clear, read, status));
        });
    }

    /**
     * Registers an ordinary editor demo for keyboard action and state retention tests.
     * @param application test application
     */
    private static void addKeyboardShortcutsPage(final Application application) {
        application.addPage("keyboard-shortcuts", (root, context) -> {
            final TextWidget status = new TextWidget("Keyboard actions: 0");
            final var actions = new java.util.concurrent.atomic.AtomicInteger();
            final Runnable invoke = () -> status.setText(
                "Keyboard actions: " + actions.incrementAndGet()
            );
            final TextArea area = new TextArea();
            area.setAccessibleName("Multiline draft");
            area.onKeyDown(new KeyboardEvent.Shortcut(KeyboardEvent.Key.ENTER,
                true, false, false, false), true, event -> invoke.run());
            final SuggestionField suggestion = new SuggestionField(List.of("Silver", "Gold"));
            suggestion.setAccessibleName("Keyboard suggestion");
            suggestion.onEnter(event -> invoke.run());
            final InputField locked = new InputField("Read-only test value");
            locked.setAccessibleName("Read-only editor");
            locked.onEnter(event -> invoke.run());
            locked.setReadOnly(true);
            final InputField disabled = new InputField("Disabled test value");
            disabled.setAccessibleName("Disabled editor");
            disabled.onEnter(event -> invoke.run());
            disabled.disable();
            final Button dispose = new Button("Dispose suggestion");
            dispose.onClick(event -> suggestion.dispose());
            root.add(new Section(area, suggestion));
            root.add(new Section(locked, disabled, dispose, status));
            root.add(new Section(new Link("Open other keyboard page", "/")));
        });
    }

    /**
     * Calculates a stable digest for browser-to-Java binary verification.
     *
     * @param data uploaded bytes
     * @return lowercase SHA-256 digest
     */
    private static String sha256(final byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (final NoSuchAlgorithmException error) {
            throw new AssertionError("SHA-256 is unavailable", error);
        }
    }
}
