/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Objects;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Verifies dimensions, reproducible output quotas and content-based format handling.
 */
public class ImageProcessorLimitsTest {
    /**
     * Owns temporary files, including the deliberately mislabeled upload.
     */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /**
     * Horizontal, vertical and square images each fit independent limits without upscaling.
     */
    @Test
    public void enforcesIndependentBoundsWithoutEnlarging() throws IOException {
        final int[][] examples = {
            {200, 100, 120, 80, 120, 60},
            {100, 200, 120, 80, 40, 80},
            {120, 120, 80, 100, 80, 80},
            {200, 100, 64, 64, 64, 32},
            {100, 200, 64, 64, 32, 64},
            {100, 100, 64, 64, 64, 64},
            {26, 13, 64, 80, 26, 13},
            {1, 200, 20, 20, 1, 20}
        };
        for (final int[] sizes : examples) {
            final BufferedImage input = new BufferedImage(sizes[0], sizes[1],
                BufferedImage.TYPE_INT_RGB);
            final var limits = new ImageOutputLimits(sizes[2], sizes[3], 50000);
            final ProcessedImage result = ImageProcessor.process(input, limits);
            checkResult(result, limits, sizes[4], sizes[5], "image/jpeg");
        }
    }

    /**
     * A single oriented raster can make independent full-size and thumbnail files.
     */
    @Test
    public void createsMainAndThumbnailFromTheSameRaster() throws IOException {
        final var input = new BufferedImage(1120, 560, BufferedImage.TYPE_INT_RGB);
        final var decoded = ImageProcessor.decodeStatic(encode(input, "jpeg"),
            ImageDecodeLimits.defaults());
        final var mainLimits = new ImageOutputLimits(1024, 1024, 1000000);
        final var thumbLimits = new ImageOutputLimits(300, 300, 50000);
        checkResult(ImageProcessor.process(decoded, mainLimits), mainLimits,
            1024, 512, "image/jpeg");
        checkResult(ImageProcessor.process(decoded, thumbLimits), thumbLimits,
            300, 150, "image/jpeg");
        assertEquals(1120, decoded.getWidth());
        assertEquals(560, decoded.getHeight());
    }

    /**
     * JPEG quality is tried before shrinking; both encoders check the actual written bytes.
     */
    @Test
    public void meetsByteBudgetsOrReportsImpossibleLimits() throws IOException {
        final BufferedImage image = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        final Random random = new Random(231L);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        final var roomy = new ImageOutputLimits(300, 200, 1000000);
        final ProcessedImage reference = ImageProcessor.process(image, roomy);
        final var exact = new ImageOutputLimits(300, 200, reference.encodedSize());
        checkResult(ImageProcessor.process(image, exact), exact, 300, 200, "image/jpeg");
        final var tighter = new ImageOutputLimits(300, 200, reference.encodedSize() - 1);
        checkResult(ImageProcessor.process(image, tighter), tighter, 300, 200, "image/jpeg");
        final var tiny = new ImageOutputLimits(300, 200, 900);
        final ProcessedImage smaller = ImageProcessor.process(image, tiny);
        assertTrue(smaller.width() < 300);
        checkResult(smaller, tiny, smaller.width(), smaller.height(), "image/jpeg");
        final byte[] png = encode(image, "png");
        final ProcessedImage lossless = ImageProcessor.processStatic(png,
            ImageDecodeLimits.defaults(), tiny);
        assertTrue(lossless.width() < 300);
        checkResult(lossless, tiny, lossless.width(), lossless.height(), "image/png");
        final var impossible = new ImageOutputLimits(300, 200, 1);
        assertThrows(ImageSizeLimitException.class,
            () -> ImageProcessor.process(image, impossible));
        assertThrows(ImageSizeLimitException.class, () -> ImageProcessor.processStatic(png,
            ImageDecodeLimits.defaults(), impossible));
        assertThrows(IllegalArgumentException.class, () -> new ImageOutputLimits(0, 1, 5));
    }

    /**
     * A PNG under a HEIC filename is still PNG and preserves transparent pixels.
     */
    @Test
    public void usesContentInsteadOfExtensionAndPreservesAlpha() throws IOException {
        final BufferedImage image = new BufferedImage(24, 16, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(1, 1, 0x80800000);
        final byte[] bytes = encode(image, "png");
        final var upload = this.folder.newFile("mislabeled.heic");
        Files.write(upload.toPath(), bytes);
        final var limits = new ImageOutputLimits(24, 16, 2000);
        final var processed = ImageProcessor.processStatic(Files.readAllBytes(upload.toPath()),
            ImageDecodeLimits.defaults(), limits);
        final BufferedImage decoded = checkResult(processed, limits, 24, 16, "image/png");
        assertEquals(0, decoded.getRGB(0, 0) >>> 24);
        assertEquals(128, decoded.getRGB(1, 1) >>> 24);
        final byte[] copy = processed.data();
        copy[0] = 0;
        assertNotEquals(0, processed.data()[0]);
        assertThrows(IOException.class, () -> ImageProcessor.decodeStatic(bytes,
            new ImageDecodeLimits(4, 32, 1024, 16384)));
        assertThrows(IOException.class, () -> ImageProcessor.decodeStatic(new byte[24],
            ImageDecodeLimits.defaults()));
    }

    /**
     * JPEG orientation is resolved before selecting the rectangular output dimensions.
     */
    @Test
    public void keepsExifOrientationOnJpegOutput() throws IOException {
        final BufferedImage image = new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, x < 40 ? 0xffee1100 : 0xff0022ee);
            }
        }
        final byte[] jpeg = encode(image, "jpeg");
        final var oriented = new ByteArrayOutputStream();
        oriented.write(jpeg, 0, 2);
        oriented.write(new byte[]{
            (byte) 0xff, (byte) 0xe1, 0, 34, 'E', 'x', 'i', 'f', 0, 0,
            'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 1, 3, 0, 1, 0, 0, 0,
            6, 0, 0, 0, 0, 0, 0, 0
        });
        oriented.write(jpeg, 2, jpeg.length - 2);
        final var limits = new ImageOutputLimits(60, 40, 20000);
        final var processed = ImageProcessor.processStatic(oriented.toByteArray(),
            ImageDecodeLimits.defaults(), limits);
        final BufferedImage result = checkResult(processed, limits, 20, 40, "image/jpeg");
        assertTrue((result.getRGB(10, 4) >> 16 & 255) > 160);
        assertTrue((result.getRGB(10, 36) & 255) > 160);
    }

    /**
     * A native HEIC fixture converts to an output decoded by normal browser codecs.
     */
    @Test
    public void convertsHeicToBrowserFormat() throws IOException {
        try (var input = Objects.requireNonNull(getClass()
                .getResourceAsStream("/images/static-heic.heic"))) {
            final var limits = new ImageOutputLimits(32, 32, 8000);
            final ProcessedImage encoded = ImageProcessor.processStatic(input.readAllBytes(),
                ImageDecodeLimits.defaults(), limits);
            final BufferedImage decoded = checkResult(encoded, limits, 32, 32, "image/jpeg");
            assertTrue((decoded.getRGB(4, 10) >> 16 & 255) > 150);
            assertTrue((decoded.getRGB(27, 10) & 255) > 150);
        }
    }

    /**
     * @param result encoded result to verify
     * @param limits requested output limits
     * @param width expected raster width
     * @param height expected raster height
     * @param mime expected encoded media type
     * @return raster decoded independently from the output
     * @throws IOException if ImageIO cannot decode the output
     */
    private static BufferedImage checkResult(final ProcessedImage result,
            final ImageOutputLimits limits, final int width, final int height, final String mime)
            throws IOException {
        assertEquals(width, result.width());
        assertEquals(height, result.height());
        assertEquals(mime, result.contentType());
        assertEquals(result.data().length, result.encodedSize());
        assertTrue(result.encodedSize() <= limits.maxEncodedBytes());
        assertTrue(width <= limits.maxWidth());
        assertTrue(height <= limits.maxHeight());
        final byte[] bytes = result.data();
        assertEquals("image/png".equals(mime) ? (byte) 0x89 : (byte) 0xff, bytes[0]);
        final BufferedImage read = ImageIO.read(new ByteArrayInputStream(bytes));
        assertNotNull(read);
        assertEquals(width, read.getWidth());
        assertEquals(height, read.getHeight());
        return read;
    }

    /**
     * @param image test image
     * @param format standard ImageIO format name
     * @return encoded fixture bytes
     * @throws IOException if ImageIO cannot encode the fixture
     */
    private static byte[] encode(final BufferedImage image, final String format)
            throws IOException {
        try (var bytes = new ByteArrayOutputStream()) {
            assertTrue(ImageIO.write(image, format, bytes));
            return bytes.toByteArray();
        }
    }
}
