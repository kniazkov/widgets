/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

/**
 * Actual dimensions, media type and encoded bytes of a processed static image.
 */
public final class ProcessedImage {
    /**
     * Pixel width of the encoded image.
     */
    private final int width;

    /**
     * Pixel height of the encoded image.
     */
    private final int height;

    /**
     * Media type of the encoded bytes.
     */
    private final String contentType;

    /**
     * Encoded image; never exposed directly to callers.
     */
    private final byte[] data;

    /**
     * Wraps newly encoded data owned exclusively by the processor.
     *
     * @param width actual width
     * @param height actual height
     * @param contentType actual media type
     * @param data independently allocated encoder output
     */
    ProcessedImage(final int width, final int height, final String contentType, final byte[] data) {
        this.width = width;
        this.height = height;
        this.contentType = contentType;
        this.data = data;
    }

    /**
     * @return the encoded image width in pixels
     */
    public int width() {
        return this.width;
    }

    /**
     * @return the encoded image height in pixels
     */
    public int height() {
        return this.height;
    }

    /**
     * @return the actual encoded MIME type
     */
    public String contentType() {
        return this.contentType;
    }

    /**
     * @return the exact file size without copying its bytes
     */
    public int encodedSize() {
        return this.data.length;
    }

    /**
     * @return a copy of the encoded bytes
     */
    public byte[] data() {
        return this.data.clone();
    }
}
