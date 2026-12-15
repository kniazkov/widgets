/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.util.Objects;

/**
 * Limits during one forward pass through a GIF; file loop count never repeats work.
 *
 * @param imageLimits encoded size, dimensions and simultaneous raster workspace limits
 * @param maxFrames maximum number of decoded frames
 * @param maxFramePixels cumulative budget for both full canvas and encoded frame pixels
 */
public record GifDecodeLimits(ImageDecodeLimits imageLimits, int maxFrames, long maxFramePixels) {
    /**
     * Requires positive animation limits as well as a non-null image decoding policy.
     */
    public GifDecodeLimits {
        Objects.requireNonNull(imageLimits, "imageLimits");
        if (maxFrames < 1 || maxFramePixels < 1L) {
            throw new IllegalArgumentException("Invalid GIF animation limits");
        }
    }

    /**
     * @return default GIF budgets for a bounded sequential pass
     */
    public static GifDecodeLimits defaults() {
        return new GifDecodeLimits(ImageDecodeLimits.defaults(), 500, 128_000_000L);
    }
}
