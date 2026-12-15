/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.OptionalInt;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Checks forward decoding of literal GIF fixtures with exact frame geometry and colors.
 */
public class GifFrameReaderTest {
    /**
     * Palette index one.
     */
    private static final int RED = 0xffff0000;
    /**
     * Palette index two.
     */
    private static final int GREEN = 0xff00ff00;
    /**
     * Palette index three.
     */
    private static final int BLUE = 0xff0000ff;

    /**
     * Compares exact logical canvas pixels and independent caller snapshots.
     */
    @Test
    public void composesOffsetsTransparencyBackgroundAndPrevious() throws IOException {
        final var gif = new Fixture(3, 2).loop(2)
            .frame(0, 0, 3, 2, 1, 4, true, 1, 0, 1, 1, 0, 1)
            .frame(1, 0, 2, 1, 3, 7, true, 2, 0)
            .frame(0, 1, 2, 1, 2, 0, true, 3, 2)
            .frame(2, 0, 1, 1, 0, 10, true, 3);
        try (var reader = GifFrameReader.open(gif.finish(), GifDecodeLimits.defaults())) {
            assertEquals(3, reader.width());
            assertEquals(2, reader.height());
            assertEquals(OptionalInt.of(2), reader.loopCount());
            final GifFrame first = reader.nextFrame();
            assertEquals(40, first.delayMillis());
            assertPixels(first, RED, 0, RED, RED, 0, RED);
            first.image().setRGB(0, 0, BLUE);
            final GifFrame second = reader.nextFrame();
            assertEquals(70, second.delayMillis());
            assertPixels(second, RED, GREEN, RED, RED, 0, RED);
            final GifFrame third = reader.nextFrame();
            assertEquals(0, third.delayMillis());
            assertPixels(third, RED, 0, RED, BLUE, GREEN, RED);
            final GifFrame fourth = reader.nextFrame();
            assertEquals(100, fourth.delayMillis());
            assertPixels(fourth, RED, 0, BLUE, 0, 0, RED);
            assertPixels(second, RED, GREEN, RED, RED, 0, RED);
            assertNull(reader.nextFrame());
            assertNull(reader.nextFrame());
        }
    }

    /**
     * Checks opaque logical background and raw infinite loop metadata.
     */
    @Test
    public void fillsOpaqueLogicalBackgroundAndKeepsInfiniteLoopMetadata() throws IOException {
        final var fixture = new Fixture(3, 1).loop(0)
            .frame(1, 0, 1, 1, 2, 1, false, 1)
            .frame(2, 0, 1, 1, 0, 1, false, 2);
        try (var reader = GifFrameReader.open(fixture.finish(), GifDecodeLimits.defaults())) {
            assertEquals(OptionalInt.of(0), reader.loopCount());
            assertPixels(reader.nextFrame(), 0xff000000, RED, 0xff000000);
            assertPixels(reader.nextFrame(), 0xff000000, 0xff000000, GREEN);
        }
    }

    /**
     * Proves a preview need not inspect the corrupt tail or retain a raster.
     */
    @Test
    public void closesEarlyWithoutTouchingCorruptLaterFrameAndKeepsLegacyFirstImage()
            throws IOException {
        final byte[] good = new Fixture(2, 1)
            .frame(0, 0, 2, 1, 0, 5, false, 1, 2).finish();
        final byte[] bad = Arrays.copyOf(good, good.length + 2);
        bad[good.length - 1] = 0x2c;
        try (var reader = GifFrameReader.open(bad, GifDecodeLimits.defaults())) {
            assertTrue(reader.loopCount().isEmpty());
            assertPixels(reader.nextFrame(), RED, GREEN);
            reader.close();
            assertNull(reader.nextFrame());
        }
        try (var reader = GifFrameReader.open(bad, GifDecodeLimits.defaults())) {
            assertPixels(reader.nextFrame(), RED, GREEN);
            assertThrows(EOFException.class, reader::nextFrame);
            assertNull(reader.nextFrame());
        }
        assertEquals(RED, ImageLoader.load("image/gif", good).getRGB(0, 0));
        assertEquals(GREEN, ImageLoader.load("image/gif", bad).getRGB(1, 0));
        assertGood(good);
    }

    /**
     * Validates input, geometry, workspace and cumulative limits separately.
     */
    @Test
    public void rejectsLimitsBeforeDecodingEachFrame() throws IOException {
        final byte[] valid = new Fixture(2, 1)
            .frame(0, 0, 2, 1, 0, 0, false, 1, 2).finish();
        assertThrows(IOException.class, () -> GifFrameReader.open(valid,
            new GifDecodeLimits(new ImageDecodeLimits(4, 2, 2, 1024), 2, 8)));
        assertThrows(IOException.class, () -> GifFrameReader.open(valid,
            new GifDecodeLimits(new ImageDecodeLimits(1024, 1, 2, 1024), 2, 8)));
        final byte[] outside = new Fixture(2, 1)
            .frame(2, 0, 1, 1, 0, 0, false, 1).finish();
        assertFailure(outside, GifDecodeLimits.defaults(), 0, "outside");
        assertFailure(valid, new GifDecodeLimits(new ImageDecodeLimits(1024, 2, 2, 48), 2, 8),
            0, "workspace");
        final byte[] twice = new Fixture(2, 1).frame(0, 0, 2, 1, 0, 0, false, 1, 2)
            .frame(0, 0, 2, 1, 0, 0, false, 2, 1).finish();
        assertFailure(twice, new GifDecodeLimits(ImageDecodeLimits.defaults(), 2, 7),
            1, "cumulative");
        assertFailure(twice, new GifDecodeLimits(ImageDecodeLimits.defaults(), 1, 10),
            1, "cumulative");
        assertGood(valid);
    }

    /**
     * Validates damaged framing and reuse with another input.
     */
    @Test
    public void rejectsTruncatedSubBlockAndBadCodeSizeThenReadsAGoodFile() throws IOException {
        final byte[] valid = new Fixture(2, 1)
            .frame(0, 0, 2, 1, 0, 0, false, 1, 2).finish();
        assertFailure(Arrays.copyOf(valid, valid.length - 3), GifDecodeLimits.defaults(),
            0, "Truncated");
        final byte[] badCode = valid.clone();
        badCode[43] = 1;
        assertNotEquals(valid[43], badCode[43]);
        assertFailure(badCode, GifDecodeLimits.defaults(), 0, "image data header");
        assertGood(valid);
    }

    /**
     * Checks a stock GIF encoder rather than only assembling small frame payloads.
     */
    @Test
    public void readsOrdinaryImageIoGif() throws IOException {
        final var raster = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < raster.getHeight(); y++) {
            for (int x = 0; x < raster.getWidth(); x++) {
                raster.setRGB(x, y, (x + y) % 2 == 0 ? RED : BLUE);
            }
        }
        final var encoded = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(raster, "GIF", encoded));
        try (var reader = GifFrameReader.open(encoded.toByteArray(), GifDecodeLimits.defaults())) {
            final var frame = reader.nextFrame().image();
            assertEquals(32, frame.getWidth());
            assertEquals(24, frame.getHeight());
            assertEquals(RED, frame.getRGB(31, 23));
            assertEquals(BLUE, frame.getRGB(30, 23));
            assertNull(reader.nextFrame());
        }
    }

    /**
     * @param data new GIF input after a previous read failed
     * @throws IOException if a good GIF does not decode
     */
    private static void assertGood(final byte[] data) throws IOException {
        try (var reader = GifFrameReader.open(data, GifDecodeLimits.defaults())) {
            assertPixels(reader.nextFrame(), RED, GREEN);
            assertNull(reader.nextFrame());
        }
    }

    /**
     * @param data encoded input
     * @param limits decode limits
     * @param preceding successful frames before the failure
     * @param message expected error detail
     * @throws IOException if an earlier read unexpectedly fails
     */
    private static void assertFailure(final byte[] data, final GifDecodeLimits limits,
            final int preceding, final String message) throws IOException {
        try (var reader = GifFrameReader.open(data, limits)) {
            for (int index = 0; index < preceding; index++) {
                reader.nextFrame();
            }
            final var error = assertThrows(IOException.class, reader::nextFrame);
            assertTrue(error.getMessage(), error.getMessage().contains(message));
            assertNull(reader.nextFrame());
        }
    }

    /**
     * @param frame decoded canvas
     * @param expected row-major ARGB pixels
     */
    private static void assertPixels(final GifFrame frame, final int... expected) {
        final var image = frame.image();
        final int width = image.getWidth();
        final int height = image.getHeight();
        final int[] actual = image.getRGB(0, 0, width, height, null, 0, width);
        assertTrue(Arrays.toString(actual), Arrays.equals(expected, actual));
    }

    /**
     * Minimal deterministic fixture builder independent of the production decoder and ImageIO.
     */
    private static final class Fixture extends ByteArrayOutputStream {
        /**
         * @param width logical canvas width
         * @param height logical canvas height
         */
        Fixture(final int width, final int height) {
            this.writeBytes("GIF89a".getBytes(StandardCharsets.US_ASCII));
            this.word(width);
            this.word(height);
            this.bytes(0x81, 0, 0, 0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 255);
        }

        /**
         * @param count raw Netscape repeat count
         * @return this fixture
         */
        Fixture loop(final int count) {
            this.bytes(0x21, 0xff, 11);
            this.writeBytes("NETSCAPE2.0".getBytes(StandardCharsets.US_ASCII));
            this.bytes(3, 1);
            this.word(count);
            this.write(0);
            return this;
        }

        /**
         * @param x left offset
         * @param y top offset
         * @param w frame width
         * @param h frame height
         * @param disposal encoded disposal
         * @param delay delay in centiseconds
         * @param transparent true to make palette index zero transparent
         * @param pixels row-major palette indices
         * @return this fixture
         */
        Fixture frame(final int x, final int y, final int w, final int h,
                final int disposal, final int delay, final boolean transparent,
                final int... pixels) {
            this.bytes(0x21, 0xf9, 4, (disposal << 2) | (transparent ? 1 : 0));
            this.word(delay);
            this.bytes(0, 0, 0x2c);
            this.word(x);
            this.word(y);
            this.word(w);
            this.word(h);
            this.bytes(0, 2);
            final int[] codes = new int[2 * pixels.length + 1];
            for (int index = 0; index < pixels.length; index++) {
                codes[2 * index] = 4;
                codes[2 * index + 1] = pixels[index];
            }
            codes[codes.length - 1] = 5;
            final byte[] encoded = new byte[(codes.length * 3 + 7) / 8];
            /*
             * Reset the LZW dictionary for each literal so codes are always three bits.
             */
            for (int index = 0; index < codes.length; index++) {
                for (int bit = 0; bit < 3; bit++) {
                    final int offset = index * 3 + bit;
                    encoded[offset / 8] |= (byte) (((codes[index] >> bit) & 1) << (offset % 8));
                }
            }
            this.write(encoded.length);
            this.writeBytes(encoded);
            this.write(0);
            return this;
        }

        /**
         * @param value little-endian word
         */
        private void word(final int value) {
            this.bytes(value, value >>> 8);
        }

        /**
         * @param values byte values
         */
        private void bytes(final int... values) {
            for (final int value : values) {
                this.write(value);
            }
        }

        /**
         * @return final encoded GIF
         */
        byte[] finish() {
            this.write(0x3b);
            return this.toByteArray();
        }
    }
}
