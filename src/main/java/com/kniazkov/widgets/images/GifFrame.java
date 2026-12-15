/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.awt.image.BufferedImage;

/**
 * An independent snapshot of the displayed logical GIF canvas.
 *
 * @param image full-size ARGB snapshot, owned by the caller
 * @param delayMillis encoded delay in milliseconds, including zero
 */
public record GifFrame(BufferedImage image, int delayMillis) {
}
