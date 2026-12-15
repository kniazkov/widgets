/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.base.Application;
import com.kniazkov.widgets.base.Options;
import com.kniazkov.widgets.base.Page;
import com.kniazkov.widgets.base.Server;
import com.kniazkov.widgets.images.ImageDecodeLimits;
import com.kniazkov.widgets.images.ImageOutputLimits;
import com.kniazkov.widgets.images.ImageProcessor;
import com.kniazkov.widgets.images.ImageSizeLimitException;
import com.kniazkov.widgets.images.ImageSource;
import com.kniazkov.widgets.images.ProcessedImage;
import com.kniazkov.widgets.view.FileLoader;
import com.kniazkov.widgets.view.ImageWidget;
import com.kniazkov.widgets.view.Panel;
import com.kniazkov.widgets.view.Section;
import com.kniazkov.widgets.view.TextWidget;
import java.io.IOException;
import java.util.Base64;

/**
 * Creates two independently bounded versions from one decoded upload.
 */
public final class StaticImageProcessingExample {
    /**
     * Prevents construction of this example launcher.
     */
    private StaticImageProcessingExample() {
    }

    /**
     * Runs the upload example.
     *
     * @param args optional listen port, default 8080
     */
    public static void main(final String[] args) {
        final int port = args.length == 0 ? 8080 : Integer.parseInt(args[0]);
        Server.start(new Application(page()), new Options.Builder().setPort(port).build());
    }

    /**
     * @return the runnable example page
     */
    public static Page page() {
        final ImageDecodeLimits decode = ImageDecodeLimits.defaults();
        final ImageOutputLimits main = new ImageOutputLimits(1024, 1024, 1000000);
        final ImageOutputLimits thumbnail = new ImageOutputLimits(300, 300, 50000);
        return (root, context) -> {
            final FileLoader loader = new FileLoader("Choose a JPEG, PNG or HEIC image");
            loader.setAcceptedFiles(".jpg,.jpeg,.png,.heic,.heif");
            final TextWidget status = new TextWidget("Choose an image to create two versions.");
            final Panel gallery = new Panel();
            root.add(new Section(loader));
            root.add(new Section(status));
            root.add(gallery);
            loader.onSelect(descriptor -> descriptor.onLoad(file -> {
                try {
                    if (file.getSize() > decode.maxEncodedBytes()) {
                        throw new IOException("Encoded image exceeds its size limit");
                    }
                    final var raster = ImageProcessor.decodeStatic(file.getContent(), decode);
                    final var fullImage = ImageProcessor.process(raster, main);
                    final var preview = ImageProcessor.process(raster, thumbnail);
                    final Section fullSection = preview("Main image", fullImage);
                    final Section thumbSection = preview("Thumbnail", preview);
                    descriptor.executeOnRoot(() -> {
                        gallery.removeAll();
                        gallery.add(fullSection);
                        gallery.add(thumbSection);
                        status.setText("Both versions are ready.");
                    });
                } catch (final ImageSizeLimitException failure) {
                    descriptor.executeOnRoot(() -> status.setText("Output limit cannot be met."));
                } catch (final IOException failure) {
                    descriptor.executeOnRoot(() -> status.setText("Image could not be processed."));
                }
            }));
        };
    }

    /**
     * @param label visible variant label
     * @param image encoded variant
     * @return preview referencing the actual encoded output
     */
    private static Section preview(final String label, final ProcessedImage image) {
        final String dataUrl = "data:" + image.contentType() + ";base64,"
            + Base64.getEncoder().encodeToString(image.data());
        final ImageWidget widget = new ImageWidget(ImageSource.fromHyperlink(dataUrl));
        widget.setAccessibleNameModel(new com.kniazkov.widgets.model.StringModel(label));
        widget.setMaxWidth("100%");
        return new Section(new TextWidget(label + ": " + image.width() + " × " + image.height()
            + ", " + image.encodedSize() + " bytes, " + image.contentType()), widget);
    }
}
