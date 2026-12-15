/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.example;

import com.kniazkov.widgets.images.GifDecodeLimits;
import com.kniazkov.widgets.images.GifFrame;
import com.kniazkov.widgets.images.GifFrameReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Prints metadata and frame delays with no collection of decoded snapshots.
 */
public final class GifFrameDecodingExample {
    /**
     * Prevents construction of this example launcher.
     */
    private GifFrameDecodingExample() {
    }

    /**
     * Demonstrates sequential decoding or just the first frame when requested.
     * @param args GIF path followed optionally by --first
     * @throws IOException if the file is unreadable or cannot be decoded within the limits
     */
    public static void main(final String[] args) throws IOException {
        if (args.length < 1 || args.length > 2
                || (args.length == 2 && !"--first".equals(args[1]))) {
            throw new IllegalArgumentException("Expected a GIF path and optional --first");
        }
        final GifDecodeLimits limits = GifDecodeLimits.defaults();
        final byte[] data;
        try (var input = Files.newInputStream(Path.of(args[0]))) {
            data = input.readNBytes(limits.imageLimits().maxEncodedBytes() + 1);
        }
        try (var reader = GifFrameReader.open(data, limits)) {
            System.out.printf("Canvas %d × %d%n", reader.width(), reader.height());
            int number = 1;
            GifFrame frame = reader.nextFrame();
            while (frame != null) {
                System.out.printf("Frame %d: %d ms%n", number, frame.delayMillis());
                if (args.length == 2) {
                    break;
                }
                number++;
                frame = reader.nextFrame();
            }
            System.out.println("Repeat count: " + reader.loopCount().orElse(-1)
                + " (-1: no extension, 0: infinite)");
        }
    }
}
