/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.OptionalInt;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Exercises two output budgets for the same input and decodes the actual outputs.
 */
public class GifSequenceEncoderTest {
    /**
     * Opaque palette entry one.
     */
    private static final int RED = 0xffff0000;

    /**
     * Opaque palette entry two.
     */
    private static final int GREEN = 0xff00ff00;

    /**
     * Opaque palette entry three.
     */
    private static final int BLUE = 0xff0000ff;

    /**
     * Compares partial frame pixels, transparency, exact cap, timing and loop metadata.
     */
    @Test
    public void preservesACompositedSequenceAtExactByteCeiling() throws IOException {
        final byte[] source = movingPixels();
        final var generous = encode(source, 4096, false);
        assertEquals("image/gif", generous.contentType());
        assertEquals(3, generous.width());
        assertEquals(2, generous.height());
        final var exact = encode(source, generous.encodedSize(), true);
        assertArrayEquals(generous.data(), exact.data());

        try (var decoder = GifFrameReader.open(exact.data(), GifDecodeLimits.defaults())) {
            assertEquals(OptionalInt.of(2), decoder.loopCount());
            assertFrame(decoder, 40, RED, 0, RED, RED, 0, RED);
            assertFrame(decoder, 70, RED, GREEN, RED, RED, 0, RED);
            assertFrame(decoder, 0, RED, 0, RED, BLUE, GREEN, RED);
            assertFrame(decoder, 100, RED, 0, BLUE, 0, 0, RED);
            assertNull(decoder.nextFrame());
        }
    }

    /**
     * Exercises still-image fallback, including extra geometric reduction when needed.
     */
    @Test
    public void fallsBackToTransparentStillAndLaterShrinksItFurther() throws IOException {
        final byte[] source = movingPixels();
        final int tryAnimated = encode(source, 4096, false).encodedSize();
        final var still = encode(source, tryAnimated - 1, true);
        assertEquals("image/png", still.contentType());
        assertEquals(still.encodedSize(), still.data().length);
        assertTrue(still.encodedSize() < tryAnimated);
        final var png = ImageIO.read(new ByteArrayInputStream(still.data()));
        assertEquals(RED, png.getRGB(0, 0));
        assertEquals(0, png.getRGB(1, 0) >>> 24);

        final var smaller = encode(source, still.encodedSize() - 1, true);
        assertEquals("image/png", smaller.contentType());
        assertTrue(smaller.encodedSize() < still.encodedSize());
        assertTrue(smaller.width() < 3 || smaller.height() < 2);
        final var smallPng = ImageIO.read(new ByteArrayInputStream(smaller.data()));
        assertEquals(smaller.width(), smallPng.getWidth());
        assertEquals(smaller.height(), smallPng.getHeight());
        assertThrows(ImageSizeLimitException.class, () -> encode(source, tryAnimated - 1, false));
        assertThrows(ImageSizeLimitException.class, () -> encode(source, 1, true));
    }

    /**
     * Checks true geometric resizing and a late loop directive.
     */
    @Test
    public void downsizesEntireCanvasAndRetainsLateLoopDirective() throws IOException {
        final int[] red = new int[96];
        final int[] green = new int[48];
        Arrays.fill(red, 1);
        Arrays.fill(green, 2);
        final byte[] source = new GifFrameReaderTest.Fixture(12, 8)
            .frame(0, 0, 12, 8, 1, 3, false, red)
            .frame(6, 0, 6, 8, 1, 6, false, green)
            .loop(0)
            .finish();
        final var output = ImageProcessor.processGif(source, GifDecodeLimits.defaults(),
            new ImageOutputLimits(6, 5, 4096), false);
        assertEquals(6, output.width());
        assertEquals(4, output.height());

        try (var decoder = GifFrameReader.open(output.data(), GifDecodeLimits.defaults())) {
            assertEquals(OptionalInt.of(0), decoder.loopCount());
            final var one = decoder.nextFrame();
            assertEquals(30, one.delayMillis());
            assertEquals(RED, one.image().getRGB(4, 2));
            final var two = decoder.nextFrame();
            assertEquals(60, two.delayMillis());
            assertEquals(RED, two.image().getRGB(1, 2));
            assertEquals(GREEN, two.image().getRGB(4, 2));
            assertNull(decoder.nextFrame());
        }

    }

    /**
     * An opaque animation falls back to actual JPEG bytes rather than a mislabeled GIF.
     */
    @Test
    public void returnsJpegForOpaqueFallback() throws IOException {
        final var builder = new GifFrameReaderTest.Fixture(3, 2).loop(2);
        for (int index = 0; index < 36; index++) {
            final int color = (index % 2) + 1;
            builder.frame(0, 0, 3, 2, 1, 1, false, color, color, color, color, color, color);
        }
        final byte[] source = builder.finish();
        final var animated = encode(source, 4096, false);
        final var fallback = encode(source, animated.encodedSize() - 1, true);
        assertEquals("image/jpeg", fallback.contentType());
        assertTrue(fallback.encodedSize() < animated.encodedSize());
        final var decoded = ImageIO.read(new ByteArrayInputStream(fallback.data()));
        assertEquals(fallback.width(), decoded.getWidth());
        assertEquals(fallback.height(), decoded.getHeight());
        assertTrue((decoded.getRGB(1, 1) & 0x00ff0000) > 0x00e00000);
    }

    /**
     * A bad header or tail is never reported as a successful fallback or an output-size error.
     */
    @Test
    public void distinguishesDamagedInputFromBudgetExhaustion() throws IOException {
        final byte[] source = movingPixels();
        final byte[] truncated = Arrays.copyOf(source, source.length - 1);
        assertFormatFailure(new byte[]{1, 2, 3}, 4096);
        assertFormatFailure(truncated, 1);
        assertFormatFailure(truncated, 4096);
        assertEquals("image/gif", encode(source, 4096, true).contentType());
    }

    /**
     * @return source GIF whose disposal changes transparency between full output snapshots
     */
    private static byte[] movingPixels() {
        return new GifFrameReaderTest.Fixture(3, 2).loop(2)
            .frame(0, 0, 3, 2, 1, 4, true, 1, 0, 1, 1, 0, 1)
            .frame(1, 0, 2, 1, 3, 7, true, 2, 0)
            .frame(0, 1, 2, 1, 2, 0, true, 3, 2)
            .frame(2, 0, 1, 1, 0, 10, true, 3).finish();
    }

    /**
     * @param data source GIF
     * @param cap output bytes
     * @param fallback whether a still is acceptable
     * @return processed result
     * @throws IOException if a limit or decoding fails
     */
    private static ProcessedImage encode(final byte[] data, final int cap, final boolean fallback)
            throws IOException {
        return ImageProcessor.processGif(data, GifDecodeLimits.defaults(),
            new ImageOutputLimits(3, 2, cap), fallback);
    }

    /**
     * @param reader actual freely decoded output
     * @param delay expected encoded delay in milliseconds
     * @param pixels expected row-major pixels
     * @throws IOException if expected output does not decode
     */
    private static void assertFrame(final GifFrameReader reader, final int delay,
            final int... pixels) throws IOException {
        final var frame = reader.nextFrame();
        assertEquals(delay, frame.delayMillis());
        assertArrayEquals(pixels, frame.image().getRGB(0, 0, 3, 2, null, 0, 3));
    }

    /**
     * @param bytes deliberately invalid inputs
     * @param cap output cap to test precedence
     */
    private static void assertFormatFailure(final byte[] bytes, final int cap) {
        final var failure = assertThrows(IOException.class, () -> encode(bytes, cap, true));
        assertFalse(failure instanceof ImageSizeLimitException);
    }
}
