/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.view;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.controller.Event;
import com.kniazkov.widgets.controller.UploadEvent;
import com.kniazkov.widgets.controller.UploadRejection;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

/**
 * Checks ordinary FileLoader rejection and retry ordering.
 */
public final class FileLoaderRejectionTest {
    /**
     * The rejection is reported once and does not replace the ordinary upload event.
     */
    @Test
    public void reportsConfiguredLimitAndAcceptsNextSelection() {
        final RootWidget root = new RootWidget(new Options.Builder().setMaxFileSize(128).build());
        final FileLoader loader = new FileLoader("Choose");
        root.add(new Section(loader));
        final List<UploadRejection> notices = new ArrayList<>();
        final List<Integer> selected = new ArrayList<>();
        loader.onRejected(notices::add);
        loader.onSelect(file -> selected.add(file.getSize()));
        try {
            final JsonObject metadata = new JsonObject();
            metadata.addNumber("fileId", 1);
            metadata.addNumber("size", 129);
            assertEquals(java.util.Optional.empty(),
                Event.UPLOAD_REJECTED.rejectionReason(loader, metadata));
            loader.handleEvent("upload rejected", metadata);
            loader.handleOversizedSelection(1, 129);
            assertEquals(
                List.of(new UploadRejection(UploadRejection.Reason.FILE_TOO_LARGE, 128)), notices);
            assertEquals(List.of(), selected);

            final UploadEvent event = new UploadEvent();
            event.fileId = 2;
            event.name = "small.txt";
            event.type = "text/plain";
            event.size = 128;
            event.totalChunks = 1;
            loader.handleUploadEvent(event);
            assertEquals(List.of(128), selected);
        } finally {
            root.closePage();
        }
    }
}
