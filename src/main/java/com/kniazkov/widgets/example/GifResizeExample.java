/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.images.GifDecodeLimits;
import com.kniazkov.widgets.images.ImageOutputLimits;
import com.kniazkov.widgets.images.ImageProcessor;
import com.kniazkov.widgets.images.ImageSizeLimitException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Saves the actual bounded GIF or still result beside a caller-selected output prefix.
 */
public final class GifResizeExample {
    /**
     * Prevents construction of this example launcher.
     */
    private GifResizeExample() {
    }

    /**
     * @param args input path, output prefix, and positive output byte cap
     * @throws IOException if the input, processing or destination fails
     */
    public static void main(final String[] args) throws IOException {
        if (args.length != 3) {
            throw new IllegalArgumentException("Expected input GIF, output prefix, byte limit");
        }
        final var decode = GifDecodeLimits.defaults();
        final byte[] source;
        try (var input = Files.newInputStream(Path.of(args[0]))) {
            source = input.readNBytes(decode.imageLimits().maxEncodedBytes() + 1);
        }
        final var limits = new ImageOutputLimits(1024, 1024, Integer.parseInt(args[2]));
        try {
            final var result = ImageProcessor.processGif(source, decode, limits, true);
            final String extension = switch (result.contentType()) {
                case "image/gif" -> ".gif";
                case "image/png" -> ".png";
                default -> ".jpg";
            };
            final Path destination = Path.of(args[1] + extension);
            Files.write(destination, result.data());
            System.out.printf("%s: %s (%d × %d, %d bytes)%n", destination, result.contentType(),
                result.width(), result.height(), result.encodedSize());
        } catch (final ImageSizeLimitException failure) {
            System.err.println("Neither animation nor first frame fits the output byte limit.");
            throw failure;
        }
    }
}
