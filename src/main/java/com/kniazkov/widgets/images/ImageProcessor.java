/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import com.kniazkov.widgets.common.Color;
import org.imgscalr.Scalr;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Objects;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * A utility class providing static methods for common image processing operations
 * such as cropping, resizing and bounded static image encoding.
 */
public final class ImageProcessor {
    /**
     * Private constructor.
     */
    private ImageProcessor() {
    }

    /**
     * Maximum number of progressively smaller candidates before trying one pixel.
     */
    private static final int MAX_SIZES = 8;

    /**
     * Bounded quality ladder for browser-compatible JPEG.
     */
    private static final float[] JPEG_QUALITIES = {0.92f, 0.75f, 0.55f, 0.35f, 0.15f};

    /**
     * PNG file signature.
     */
    private static final byte[] PNG_SIGNATURE = {
        (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10
    };

    /**
     * Known HEVC image brands, excluding AVIF and generic container brands.
     */
    private static final Set<String> HEIC_BRANDS = Set.of(
        "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs"
    );

    /**
     * Decodes JPEG, PNG or HEIC by content rather than trusting a filename or MIME hint.
     * JPEG EXIF orientation is applied before considering the output dimensions.
     *
     * @param data encoded input image
     * @param decodeLimits input decoding limits
     * @return the oriented raster, reusable for multiple independent output sizes
     * @throws IOException for unsupported, invalid or excessive input
     */
    public static BufferedImage decodeStatic(final byte[] data,
            final ImageDecodeLimits decodeLimits) throws IOException {
        return ImageLoader.load(staticContentType(data, decodeLimits), data, decodeLimits);
    }

    /**
     * Decodes and re-encodes a static image under independent input and output limits.
     * JPEG stays JPEG; PNG stays PNG; HEIC is converted to PNG if its raster contains
     * transparency, and otherwise to JPEG. Images are never enlarged.
     *
     * @param data encoded JPEG, PNG or HEIC image
     * @param decodeLimits input decoding limits
     * @param outputLimits output width, height and byte limits
     * @return image with actual output dimensions and MIME type
     * @throws ImageSizeLimitException if no candidate fits the output byte limit
     * @throws IOException for unsupported input or a decoding or encoding failure
     */
    public static ProcessedImage processStatic(final byte[] data,
            final ImageDecodeLimits decodeLimits, final ImageOutputLimits outputLimits)
            throws IOException {
        Objects.requireNonNull(outputLimits, "output limits");
        final String type = staticContentType(data, decodeLimits);
        final BufferedImage raster = ImageLoader.load(type, data, decodeLimits);
        return process(raster, outputLimits,
            "image/png".equals(type) || "image/heic".equals(type) && hasTransparency(raster));
    }

    /**
     * Encodes a caller-owned raster as PNG when it contains transparency, otherwise as JPEG.
     * The raster is not changed. The same source can be reused for a main image and a thumbnail.
     *
     * @param source raster that the caller has already decoded
     * @param limits output width, height and byte limits
     * @return result satisfying all three output limits
     * @throws ImageSizeLimitException if no candidate fits the output byte limit
     * @throws IOException if encoding fails
     */
    public static ProcessedImage process(final BufferedImage source,
            final ImageOutputLimits limits) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(limits, "output limits");
        return process(source, limits, hasTransparency(source));
    }

    /**
     * Tests transparency before selecting the output encoder.
     *
     * @param source input raster
     * @return whether any pixel is not fully opaque
     */
    private static boolean hasTransparency(final BufferedImage source) {
        if (!source.getColorModel().hasAlpha()) {
            return false;
        }
        final int width = source.getWidth();
        final int[] row = new int[width];
        for (int y = 0; y < source.getHeight(); y++) {
            source.getRGB(0, y, width, 1, row, 0, width);
            for (final int pixel : row) {
                if ((pixel >>> 24) != 255) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Reads only signatures or the first ISO BMFF file type box.
     *
     * @param data image bytes
     * @param limits decoding limits checked before inspecting the header
     * @return detected image MIME type
     * @throws IOException if encoded input exceeds its budget or has no supported signature
     */
    private static String staticContentType(final byte[] data, final ImageDecodeLimits limits)
            throws IOException {
        Objects.requireNonNull(data, "image bytes");
        Objects.requireNonNull(limits, "decode limits").checkEncoded(data.length);
        if (data.length >= 3 && data[0] == (byte) 0xff && data[1] == (byte) 0xd8
                && data[2] == (byte) 0xff) {
            return "image/jpeg";
        }
        if (data.length >= PNG_SIGNATURE.length
                && Arrays.equals(data, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0,
                    PNG_SIGNATURE.length)) {
            return "image/png";
        }
        if (hasHeicBrand(data)) {
            return "image/heic";
        }
        throw new IOException("Unsupported static image format");
    }

    /**
     * Recognizes HEIC's major or compatible brand inside a whole file type box.
     *
     * @param data encoded image bytes
     * @return whether the first box names a supported HEIC brand
     */
    private static boolean hasHeicBrand(final byte[] data) {
        if (data.length < 16 || data[4] != 'f' || data[5] != 't' || data[6] != 'y'
                || data[7] != 'p') {
            return false;
        }
        final ByteBuffer header = ByteBuffer.wrap(data);
        final long length = Integer.toUnsignedLong(header.getInt());
        final int majorOffset = length == 1 ? 16 : 8;
        final long boxEnd;
        if (length == 1 && data.length >= 24) {
            boxEnd = header.getLong(8);
        } else {
            boxEnd = length == 0 ? data.length : length;
        }
        if (boxEnd < majorOffset + 8 || boxEnd > data.length) {
            return false;
        }
        if (HEIC_BRANDS.contains(new String(data, majorOffset, 4,
                StandardCharsets.US_ASCII))) {
            return true;
        }
        for (int offset = majorOffset + 8; offset <= boxEnd - 4; offset += 4) {
            if (HEIC_BRANDS.contains(new String(data, offset, 4, StandardCharsets.US_ASCII))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resizes a GIF sequence to the largest bounded dimensions. With fallback enabled, a valid
     * source whose animation exceeds the byte limit returns an independently bounded first
     * frame in PNG or JPEG.
     *
     * @param data encoded GIF
     * @param decodeLimits input and cumulative decoding policy
     * @param outputLimits independent width, height and byte ceilings
     * @param fallbackToFirstFrame whether a still image can replace an oversized animation
     * @return encoded animation or still, distinguished by its actual content type
     * @throws ImageSizeLimitException if no permitted output fits the byte limit
     * @throws IOException if the input is invalid, an input limit is reached, or encoding fails
     */
    public static ProcessedImage processGif(final byte[] data, final GifDecodeLimits decodeLimits,
            final ImageOutputLimits outputLimits, final boolean fallbackToFirstFrame)
            throws IOException {
        return GifSequenceEncoder.process(data, decodeLimits,
            Objects.requireNonNull(outputLimits, "outputLimits"), fallbackToFirstFrame);
    }

    /**
     * @param width original width
     * @param height original height
     * @param limits target dimensions and bytes
     * @return common aspect-preserving scale with no enlargement
     */
    static double fitScale(final int width, final int height, final ImageOutputLimits limits) {
        return Math.min(1.0, Math.min(
            (double) limits.maxWidth() / width, (double) limits.maxHeight() / height));
    }

    /**
     * Tries the largest bounded raster first and scales from the original on every attempt.
     *
     * @param source source image
     * @param limits output limits
     * @param png whether to select PNG instead of JPEG
     * @return encoded result
     * @throws IOException on encoder failure or if the output cannot fit
     */
    private static ProcessedImage process(final BufferedImage source,
            final ImageOutputLimits limits, final boolean png) throws IOException {
        final Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName(
            png ? "png" : "jpeg"
        );
        if (!writers.hasNext()) {
            throw new IOException("No standard image encoder installed");
        }
        final ImageWriter writer = writers.next();
        try {
            double scale = fitScale(source.getWidth(), source.getHeight(), limits);
            int previousWidth = 0;
            int previousHeight = 0;
            for (int attempt = 0; attempt <= MAX_SIZES; attempt++) {
                final boolean smallest = attempt == MAX_SIZES;
                final int width = smallest ? 1 : Math.max(1,
                    Math.min(limits.maxWidth(), (int) Math.round(source.getWidth() * scale)));
                final int height = smallest ? 1 : Math.max(1,
                    Math.min(limits.maxHeight(), (int) Math.round(source.getHeight() * scale)));
                scale *= 0.65;
                if (width == previousWidth && height == previousHeight) {
                    continue;
                }
                final BufferedImage image = scaleForEncoder(source, width, height, png);
                final byte[] bytes = tryEncode(writer, image, limits.maxEncodedBytes(), png);
                if (bytes != null) {
                    final String contentType = png ? "image/png" : "image/jpeg";
                    return new ProcessedImage(width, height, contentType, bytes);
                }
                previousWidth = width;
                previousHeight = height;
                if (width == 1 && height == 1) {
                    break;
                }
            }
            throw new ImageSizeLimitException(limits.maxEncodedBytes());
        } finally {
            writer.dispose();
        }
    }

    /**
     * Produces a standard RGB or ARGB raster for the ImageIO writer.
     *
     * @param source original image
     * @param width target width
     * @param height target height
     * @param png whether to preserve the alpha channel
     * @return scaled and normalized raster
     */
    static BufferedImage scaleForEncoder(final BufferedImage source, final int width,
            final int height, final boolean png) {
        final int type = png ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        if (source.getWidth() == width && source.getHeight() == height
                && source.getType() == type) {
            return source;
        }
        final BufferedImage image = new BufferedImage(width, height, type);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    /**
     * Tries a bounded quality ladder without changing the selected raster dimensions.
     *
     * @param writer ImageIO encoder
     * @param image image to encode
     * @param limit output byte limit
     * @param png whether quality is fixed by the PNG format
     * @return encoded bytes, or null when no quality setting fits at this size
     * @throws IOException if the encoder fails for a reason other than the byte limit
     */
    private static byte[] tryEncode(final ImageWriter writer, final BufferedImage image,
            final int limit, final boolean png) throws IOException {
        final ImageWriteParam parameters = writer.getDefaultWriteParam();
        final int attempts = png ? 1 : JPEG_QUALITIES.length;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (!png) {
                parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                parameters.setCompressionQuality(JPEG_QUALITIES[attempt]);
            }
            final var bytes = new ByteArrayOutputStream();
            try (var output = new BoundedImageOutput(bytes, limit)) {
                writer.setOutput(output);
                try {
                    writer.write(null, new IIOImage(image, null, null), parameters);
                    output.flush();
                    if (bytes.size() <= limit) {
                        return bytes.toByteArray();
                    }
                } catch (final IOException failure) {
                    if (!output.exceeded()) {
                        throw failure;
                    }
                } finally {
                    writer.reset();
                }
            }
        }
        return null;
    }

    /**
     * Stops an oversized attempt before the seekable encoding buffer grows beyond the cap.
     */
    static final class BoundedImageOutput extends MemoryCacheImageOutputStream {
        /**
         * Maximum end position for writes by this encoder attempt.
         */
        private final int limit;

        /**
         * Distinguishes the expected cap signal from another ImageIO failure.
         */
        private boolean exceeded;

        /**
         * @param bytes destination owned by the encoder attempt
         * @param limit maximum encoded length
         */
        BoundedImageOutput(final ByteArrayOutputStream bytes, final int limit) {
            super(bytes);
            this.limit = limit;
        }

        @Override
        public void write(final int value) throws IOException {
            checkBudget(1);
            super.write(value);
        }

        @Override
        public void write(final byte[] data, final int offset, final int length)
                throws IOException {
            checkBudget(length);
            super.write(data, offset, length);
        }

        /**
         * @return whether the encoder attempted to write beyond the byte cap
         */
        boolean exceeded() {
            return this.exceeded;
        }

        /**
         * @param length requested write length
         * @throws IOException if the write would exceed the cap
         */
        private void checkBudget(final int length) throws IOException {
            if (length > this.limit - getStreamPosition()) {
                this.exceeded = true;
                throw new ImageSizeLimitException(this.limit);
            }
        }
    }

    /**
     * Crops the image to a square by taking the largest possible centered square region.
     *
     * @param src the source image to be cropped
     * @return a new square {@link BufferedImage} with the ARGB format
     */
    public static BufferedImage cropToSquare(final BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.min(w, h);

        int x = (w - side) / 2;
        int y = (h - side) / 2;

        final BufferedImage sub = src.getSubimage(x, y, side, side);
        return copyAsARGB(sub);
    }

    /**
     * Resizes an image to fit within a square bounding box of the specified size,
     * preserving aspect ratio. Does not upscale images that are already smaller.
     *
     * @param src the source image to be resized
     * @param maxSize the maximum width and height of the resulting image
     * @return a new {@link BufferedImage} with the ARGB format, resized if necessary
     * @throws IllegalArgumentException if {@code maxSize} is not positive
     */
    public static BufferedImage resizeToFit(final BufferedImage src, final int maxSize) {
        return resizeToFit(src, maxSize, false);
    }

    /**
     * Resizes an image to fit within a square bounding box of the specified size,
     * preserving aspect ratio. Allows control over upscaling behavior.
     *
     * @param src  the source image to be resized
     * @param maxSize the maximum width and height of the resulting image
     * @param allowUpscale if {@code true}, smaller images will be enlarged to fit the box;
     *  if {@code false}, they will be returned unchanged
     * @return a new {@link BufferedImage} with the ARGB format, resized according to the rules
     * @throws IllegalArgumentException if {@code maxSize} is not positive
     */

    public static BufferedImage resizeToFit(final BufferedImage src, final int maxSize,
            final boolean allowUpscale) {
        if (maxSize <= 0) {
            throw new IllegalArgumentException("maxSize must be &gt; 0");
        }
        int w = src.getWidth();
        int h = src.getHeight();
        if (!allowUpscale && w <= maxSize && h <= maxSize) {
            return copyAsARGB(src);
        }
        final Scalr.Mode mode = (w >= h) ? Scalr.Mode.FIT_TO_WIDTH : Scalr.Mode.FIT_TO_HEIGHT;
        final  BufferedImage argb = (src.getType() == BufferedImage.TYPE_INT_ARGB) ?
            src : copyAsARGB(src);
        final BufferedImage scaled = Scalr.resize(
            argb,
            Scalr.Method.ULTRA_QUALITY,
            mode,
            maxSize,
            maxSize,
            Scalr.OP_ANTIALIAS
        );
        return (scaled.getType() == BufferedImage.TYPE_INT_ARGB) ? scaled : copyAsARGB(scaled);
    }

    /**
     * Creates a copy of the given image, ensuring it uses the {@link BufferedImage#TYPE_INT_ARGB}
     * format. All rendering hints are set for maximum quality during the conversion.
     *
     * @param src the source image to copy
     * @return an ARGB-format copy of the source image
     */
    private static BufferedImage copyAsARGB(final BufferedImage src) {
        final BufferedImage dst = new BufferedImage(
            src.getWidth(),
            src.getHeight(),
            BufferedImage.TYPE_INT_ARGB
        );
        final Graphics2D g = dst.createGraphics();
        g.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            RenderingHints.VALUE_INTERPOLATION_BICUBIC
        );
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return dst;
    }

    /**
     * Replaces all pixels of a specified source color with a target color in an image.
     * Only pixels that exactly match the source color (including alpha) will be replaced.
     * The operation preserves the original image's dimensions and transparency information.
     *
     * @param image the source image with ARGB format (will be copied, not modified)
     * @param sourceColor the color to replace (including alpha component)
     * @param targetColor the color to replace with (including alpha component)
     * @return a new {@link BufferedImage} with the specified color replaced
     */
    public static BufferedImage replaceColor(final BufferedImage image,
            final Color sourceColor, final Color targetColor) {
        final BufferedImage result = copyAsARGB(image);
        final int sourceRGB = sourceColor.pack();
        final int targetRGB = targetColor.pack();
        final int width = result.getWidth();
        final int height = result.getHeight();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                final int pixel = result.getRGB(x, y);
                if (pixel == sourceRGB) {
                    result.setRGB(x, y, targetRGB);
                }
            }
        }
        return result;
    }

    /**
     * Replaces all pixels of a specified source color with a target color in an image,
     * ignoring alpha channel during color matching. Only the RGB components are compared,
     * while alpha transparency is preserved from the original pixel.
     * @param image the source image with ARGB format (will be copied, not modified)
     * @param sourceColor the color to replace (alpha component is ignored during matching)
     * @param targetColor the color to replace with (alpha component will be combined with original)
     * @return a new {@link BufferedImage} with the specified color replaced
     */
    public static BufferedImage replaceColorIgnoreAlpha(final BufferedImage image,
            final Color sourceColor, final Color targetColor) {
        final BufferedImage result = copyAsARGB(image);
        final int mask = 0x00FFFFFF;
        final int sourceRGB = sourceColor.pack() & mask;
        final int targetRGB = targetColor.pack() & mask;
        final int targetAlpha = targetColor.getAlpha();
        final int width = result.getWidth();
        final int height = result.getHeight();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                final int pixel = result.getRGB(x, y);
                if ((pixel & mask) == sourceRGB) {
                    final int origAlpha = (pixel >>> 24) & 0xFF;
                    if (origAlpha == 0) {
                        continue;
                    }
                    final int finalAlpha = (origAlpha * targetAlpha + 127) / 255;
                    if (targetAlpha == 0) {
                        result.setRGB(x, y, 0x00000000);
                    } else {
                        int finalColor = (finalAlpha << 24) | targetRGB;
                        result.setRGB(x, y, finalColor);
                    }
                }
            }
        }
        return result;
    }
}
