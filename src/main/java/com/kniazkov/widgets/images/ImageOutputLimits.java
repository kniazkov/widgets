/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

/**
 * Independent limits for an encoded static image.
 *
 * @param maxWidth maximum output width in pixels
 * @param maxHeight maximum output height in pixels
 * @param maxEncodedBytes maximum output file size in bytes
 */
public record ImageOutputLimits(int maxWidth, int maxHeight, int maxEncodedBytes) {
    /**
     * Requires strictly positive limits.
     */
    public ImageOutputLimits {
        if (maxWidth < 1 || maxHeight < 1 || maxEncodedBytes < 1) {
            throw new IllegalArgumentException("Invalid image output limits");
        }
    }
}
