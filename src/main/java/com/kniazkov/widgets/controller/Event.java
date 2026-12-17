/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.controller;

import com.kniazkov.json.JsonElement;
import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.view.ComboBox;
import com.kniazkov.widgets.view.DataTable;
import com.kniazkov.widgets.view.SplitPane;
import com.kniazkov.widgets.view.Slider;
import com.kniazkov.widgets.view.TypedChoice;
import java.util.List;
import com.kniazkov.widgets.view.FileLoader;
import com.kniazkov.widgets.view.InputField;
import com.kniazkov.widgets.view.ModalPopup;
import com.kniazkov.widgets.view.HasCheckedState;
import com.kniazkov.widgets.view.HasSelectedIndex;
import com.kniazkov.widgets.view.HasTextInput;
import com.kniazkov.widgets.view.RadioButton;
import com.kniazkov.widgets.view.SortableSection;
import com.kniazkov.widgets.view.Widget;
import java.util.Collections;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Represents a logical user interface event such as a click, text input, or pointer movement.
 * <p>
 * Each {@code Event<T>} describes:
 * <ul>
 *   <li>the event’s unique name ({@link #getName()});</li>
 *   <li>the type of its payload ({@code T});</li>
 *   <li>how to parse that payload from a {@link JsonObject} ({@link #parseData(JsonObject)});</li>
 *   <li>optional logic to apply to a {@link Widget} when the event is received
 *       ({@link #updateWidget(Widget, Object)}).</li>
 * </ul>
 *
 * @param <T> the type of the event data payload
 */
public abstract class Event<T> {
    /**
     * Creates an event.
     */
    public Event() {
    }

    /**
     * Returns the unique string identifier of this event.
     * The name is used for serialization, deserialization, and lookup
     * in the global event registry.
     *
     * @return the unique event name (e.g. {@code "click"})
     */
    public abstract String getName();

    /**
     * Parses the event data from a JSON object representation.
     *
     * @param object the JSON object describing the event
     * @return the deserialized event payload
     */
    public abstract T parseData(JsonObject object);

    /**
     * Applies the event’s effect to the specified widget.
     * <p>
     * Default implementation does nothing. Concrete event types may override this
     * to synchronize widget models with event data (for example,
     * {@link #TEXT_INPUT} updates the widget’s text model).
     *
     * @param widget the widget affected by this event
     * @param data the parsed event payload
     */
    public void updateWidget(final Widget<?> widget, final T data) {
        /*
         * do nothing for default
         */
    }

    /**
     * Validates an untrusted event without updating models or invoking controllers.
     * @param widget target widget
     * @param object payload
     * @return stable protocol rejection code, or empty for an admissible event
     */
    public java.util.Optional<String> rejectionReason(final Widget<?> widget,
            final JsonObject object) {
        return EventValidation.rejection(this, widget, object);
    }

    @Override
    public String toString() {
        return this.getName();
    }

    /**
     * Processes the event on the given widget.
     *
     * @param widget the widget receiving the event
     * @param object the serialized event data
     */
    public void process(final Widget<?> widget, final JsonObject object) {
        if (this.rejectionReason(widget, object).isPresent()) {
            return;
        }
        final Controller<T> controller = widget.getController(this);
        final T data = this.parseData(object);
        this.updateWidget(widget, data);
        controller.handleEvent(data);
    }

    /**
     * A no-op placeholder event used when lookup fails.
     */
    public static final Event<Object> STUB = new Event<Object>() {
        @Override
        public String getName() {
            return "?";
        }

        @Override
        public Object parseData(final JsonObject object) {
            return null;
        }
    };

    /**
     * Event triggered when text input occurs in a text field.
     */
    public static final Event<String> TEXT_INPUT = new Event<String>() {
        @Override
        public String getName() {
            return "text input";
        }

        @Override
        public String parseData(final JsonObject object) {
            final var text = object.get("text");
            return text.isString() ? text.stringValue() : null;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final String data) {
            if (widget instanceof HasTextInput) {
                ((HasTextInput) widget).getTextModel().setData(data);
            }
        }
    };

    /**

     * An explicitly subscribed press or release from an editable field.

     */
    public static final Event<KeyboardEvent> KEYBOARD = new Event<KeyboardEvent>() {
        @Override
        public String getName() {
            return "keyboard";
        }

        @Override
        public KeyboardEvent parseData(final JsonObject object) {
            return KeyboardEvent.parse(object);
        }

        @Override
        public void process(final Widget<?> widget, final JsonObject object) {
            if (widget instanceof InputField input
                    && this.rejectionReason(widget, object).isEmpty()) {
                input.dispatchKeyboardEvent(this.parseData(object));
            }
        }
    };

    /**
     * Event triggered when a widget's checked state changes.
     */
    public static final Event<Boolean> CHECK = new Event<Boolean>() {
        @Override
        public String getName() {
            return "check";
        }

        @Override
        public Boolean parseData(final JsonObject object) {
            return object.get("state").booleanValue();
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Boolean data) {
            if (widget instanceof HasCheckedState
                && (!(widget instanceof RadioButton) || data)) {
                ((HasCheckedState) widget).getCheckedStateModel().setData(data);
            }
        }
    };

    /**
     * Event triggered when a selection control chooses a position.
     */
    public static final Event<Integer> SELECT = new Event<Integer>() {
        @Override
        public String getName() {
            return "select";
        }

        @Override
        public Integer parseData(final JsonObject object) {
            return object.get("index").intValue();
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Integer data) {
            if (widget instanceof HasSelectedIndex) {
                ((HasSelectedIndex) widget).setSelectedIndex(data);
            }
        }
    };

    /**
     * Stable selection keys for typed widgets. Typed values are only looked up server-side.
     */
    public static final Event<JsonObject> CHOOSE_KEYS = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "choose keys";
        }

        @Override
        public JsonObject parseData(final JsonObject object) {
            return object;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof TypedChoice<?> choice) {
                choice.choose(choiceKeys(data));
            }
        }
    };

    /**
     * Search, cancel or fetch the next page of one dated combo-box query.
     */
    public static final Event<JsonObject> CHOICE_SEARCH = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "choice search";
        }

        @Override
        public JsonObject parseData(final JsonObject object) {
            return object;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof ComboBox<?> combo) {
                combo.search(data.get("action").stringValue(), data.get("text").stringValue(),
                    data.get("serial").intValue());
            }
        }
    };

    /**
     * @param data validated selection payload
     * @return immutable key list
     */
    static List<String> choiceKeys(final JsonObject data) {
        return data.get("keys").toJsonArray().orElseThrow().stream()
            .map(JsonElement::stringValue).toList();
    }

    /**
     * Generation-checked commands for anchored overlays.
     */
    public static final Event<JsonObject> OVERLAY_COMMAND = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "overlay command";
        }
        @Override
        public JsonObject parseData(final JsonObject data) {
            return data;
        }
        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof com.kniazkov.widgets.view.AnchoredOverlay overlay) {
                overlay.processOverlayCommand(data);
            }
        }
    };

    /**
     * Explicit dismissal of a retained notification owned by one outlet.
     */
    public static final Event<JsonObject> TOAST_DISMISS = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "toast dismiss";
        }
        @Override
        public JsonObject parseData(final JsonObject data) {
            return data;
        }
        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof com.kniazkov.widgets.view.Toast toast) {
                toast.dismiss(data.get("id").stringValue());
            }
        }
    };

    /**
     * Final tick from a completed range edit.
     */
    public static final Event<Integer> SLIDER_COMMIT = new Event<Integer>() {
        @Override
        public String getName() {
            return "slider commit";
        }

        @Override
        public Integer parseData(final JsonObject object) {
            return object.get("index").intValue();
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Integer index) {
            if (widget instanceof Slider slider) {
                slider.getValueModel().select(index);
            }
        }
    };

    /**
     * Committed percentage from a pointer or keyboard resize.
     */
    public static final Event<Integer> SPLIT_RESIZE = new Event<Integer>() {
        @Override
        public String getName() {
            return "split resize";
        }

        @Override
        public Integer parseData(final JsonObject object) {
            return object.get("position").intValue();
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Integer position) {
            if (widget instanceof SplitPane pane) {
                pane.setPosition(position);
            }
        }
    };

    /**
     * Scoped commands from the lazy tree, not arbitrary application input.
     */
    public static final Event<JsonObject> TREE_VIEW = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "tree command";
        }

        @Override
        public JsonObject parseData(final JsonObject object) {
            return object;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof com.kniazkov.widgets.view.TreeView tree) {
                tree.command(data.get("action").stringValue(), data.get("key").stringValue());
            }
        }
    };

    /**
     * Scoped commands from the provider-backed table, not arbitrary application input.
     */
    public static final Event<JsonObject> DATA_TABLE = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "data table command";
        }

        @Override
        public JsonObject parseData(final JsonObject object) {
            return object;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof DataTable table) {
                table.command(data.get("action").stringValue(), data.get("value").stringValue(),
                    data.get("checked").booleanValue());
            }
        }
    };

    /**
     * Versioned child move. Invalid requests must not invoke application controllers.
     */
    public static final Event<ReorderEvent> REORDER = new Event<ReorderEvent>() {
        @Override
        public String getName() {
            return "reorder";
        }

        @Override
        public ReorderEvent parseData(final JsonObject object) {
            return object.toJavaObject(ReorderEvent.class);
        }

        @Override
        public void process(final Widget<?> widget, final JsonObject object) {
            if (this.rejectionReason(widget, object).isPresent()) {
                return;
            }
            final ReorderEvent data = this.parseData(object);
            if (widget instanceof SortableSection section && section.acceptReorder(data)) {
                widget.getController(this).handleEvent(data);
            }
        }
    };

    /**
     * A backdrop activation requesting dismissal of an enabled modal popup.
     * The server rechecks the current policy, including changes made while the event was in flight.
     */
    public static final Event<Void> DISMISS = new Event<Void>() {
        @Override
        public String getName() {
            return "dismiss";
        }

        @Override
        public Void parseData(final JsonObject object) {
            return null;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Void data) {
            if (widget instanceof ModalPopup popup && popup.isCloseOnOutsideClick()) {
                popup.dismiss();
            }
        }
    };

    /**
     * Escape activation requesting dismissal of a modal that allows keyboard closing.
     */
    public static final Event<Void> DISMISS_BY_ESCAPE = new Event<Void>() {
        @Override
        public String getName() {
            return "dismiss by escape";
        }

        @Override
        public Void parseData(final JsonObject object) {
            return null;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Void data) {
            if (widget instanceof ModalPopup popup && popup.isCloseOnEscape()) {
                popup.dismiss();
            }
        }
    };

    /**
     * Event triggered when a widget receives focus.
     */
    public static final Event<Void> FOCUS = new Event<Void>() {
        @Override
        public String getName() {
            return "focus";
        }

        @Override
        public Void parseData(final JsonObject object) {
            return null;
        }
    };

    /**
     * Event triggered when a widget loses focus.
     */
    public static final Event<Void> BLUR = new Event<Void>() {
        @Override
        public String getName() {
            return "blur";
        }

        @Override
        public Void parseData(final JsonObject object) {
            return null;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final Void data) {
            if (widget instanceof InputField editor) {
                editor.markFormEditorTouched();
            }
        }
    };

    /**
     * Event triggered when a pointer click occurs on a widget.
     */
    public static final Event<PointerEvent> CLICK = new Event<PointerEvent>() {
        @Override
        public String getName() {
            return "click";
        }

        @Override
        public PointerEvent parseData(final JsonObject object) {
            return object.toJavaObject(PointerEvent.class);
        }
    };

    /**
     * Event triggered when the pointer enters the widget’s area (hover start).
     */
    public static final Event<PointerEvent> POINTER_ENTER = new Event<PointerEvent>() {
        @Override
        public String getName() {
            return "pointer enter";
        }

        @Override
        public PointerEvent parseData(final JsonObject object) {
            return object.toJavaObject(PointerEvent.class);
        }
    };

    /**
     * Event triggered when the pointer leaves the widget’s area (hover end).
     */
    public static final Event<PointerEvent> POINTER_LEAVE = new Event<PointerEvent>() {
        @Override
        public String getName() {
            return "pointer leave";
        }

        @Override
        public PointerEvent parseData(final JsonObject object) {
            return object.toJavaObject(PointerEvent.class);
        }
    };

    /**
     * Event triggered when a pointer button is pressed down over the widget.
     */
    public static final Event<PointerEvent> POINTER_DOWN = new Event<PointerEvent>() {
        @Override
        public String getName() {
            return "pointer down";
        }

        @Override
        public PointerEvent parseData(final JsonObject object) {
            return object.toJavaObject(PointerEvent.class);
        }
    };

    /**
     * Event triggered when a pointer button is released over the widget.
     */
    public static final Event<PointerEvent> POINTER_UP = new Event<PointerEvent>() {
        @Override
        public String getName() {
            return "pointer up";
        }

        @Override
        public PointerEvent parseData(final JsonObject object) {
            return object.toJavaObject(PointerEvent.class);
        }
    };

    /**
     * Event triggered immediately after the browser selects a file for upload.
     */
    public static final Event<UploadEvent> UPLOAD = new Event<UploadEvent>() {
        @Override
        public String getName() {
            return "upload";
        }

        @Override
        public UploadEvent parseData(final JsonObject object) {
            return object.toJavaObject(UploadEvent.class);
        }

        @Override
        public void updateWidget(final Widget<?> widget, final UploadEvent data) {
            if (widget instanceof FileLoader) {
                ((FileLoader) widget).handleUploadEvent(data);
            }
        }
    };

    /**
     * Oversized selection metadata; no upload descriptor or file body is sent.
     */
    public static final Event<JsonObject> UPLOAD_REJECTED = new Event<JsonObject>() {
        @Override
        public String getName() {
            return "upload rejected";
        }

        @Override
        public JsonObject parseData(final JsonObject object) {
            return object;
        }

        @Override
        public void updateWidget(final Widget<?> widget, final JsonObject data) {
            if (widget instanceof FileLoader loader) {
                loader.handleOversizedSelection(
                    data.get("fileId").intValue(), data.get("size").longValue());
            }
        }
    };

    /**
     * Managed upload cancellation, removal and retry requests.
     */
    public static final Event<UploadCommand> UPLOAD_COMMAND = new Event<UploadCommand>() {
        @Override
        public String getName() {
            return "upload command";
        }
        @Override
        public UploadCommand parseData(final JsonObject object) {
            return object.toJavaObject(UploadCommand.class);
        }
        @Override
        public void updateWidget(final Widget<?> widget, final UploadCommand data) {
            if (widget instanceof com.kniazkov.widgets.view.UploadManager manager) {
                manager.command(data);
            }
        }
    };

    /**

     * Global event registry.

     */
    private static final Map<String, Event<?>> REGISTRY =
        Collections.unmodifiableMap(
            Stream.of(
                TEXT_INPUT,
                KEYBOARD,
                CHECK,
                SELECT,
                CHOOSE_KEYS,
                CHOICE_SEARCH,
                DATA_TABLE,
                TREE_VIEW,
                SPLIT_RESIZE,
                SLIDER_COMMIT,
                TOAST_DISMISS,
                OVERLAY_COMMAND,
                REORDER,
                DISMISS,
                DISMISS_BY_ESCAPE,
                FOCUS,
                BLUR,
                CLICK,
                POINTER_ENTER,
                POINTER_LEAVE,
                POINTER_DOWN,
                POINTER_UP,
                UPLOAD,
                UPLOAD_REJECTED,
                UPLOAD_COMMAND
            ).collect(Collectors.toMap(Event::getName, e -> e))
        );

    /**
     * Looks up an event by its name.
     *
     * @param name the event name (case-sensitive)
     * @return the matching {@link Event}, or {@link #STUB} if not found
     */
    public static Event<?> getByName(final String name) {
        return REGISTRY.getOrDefault(name, STUB);
    }
}
