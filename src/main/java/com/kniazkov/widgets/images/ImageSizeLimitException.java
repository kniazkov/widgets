/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.io.IOException;

/**
 * No image in the selected output format fits the requested limits.
 */
public final class ImageSizeLimitException extends IOException {
    /**
     * Serialization version for the exception.
     */
    private static final long serialVersionUID = 1L;

    /**
     * Reports the exhausted output budget.
     *
     * @param maxEncodedBytes requested output byte limit
     */
    ImageSizeLimitException(final int maxEncodedBytes) {
        super("Image cannot fit within " + maxEncodedBytes + " encoded bytes");
    }
}
