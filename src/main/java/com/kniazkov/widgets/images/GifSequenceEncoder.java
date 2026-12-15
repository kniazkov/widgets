/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.OptionalInt;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadataNode;

/**
 * Bounded, single-pass GIF sequence encoding for {@link ImageProcessor}.
 */
final class GifSequenceEncoder {
    /**
     * A native metadata format supported by the standard GIF writer.
     */
    private static final String METADATA = "javax_imageio_gif_image_1.0";

    /**
     * Number of bytes in the Netscape loop extension.
     */
    private static final int LOOP_SIZE = 19;

    /**
     * Number of GIF palette entries available for opaque colors.
     */
    private static final int OPAQUE_COLORS = 255;

    /**
     * Prevents construction of this utility.
     */
    private GifSequenceEncoder() {
    }

    /**
     * @param data source GIF
     * @param decode input and cumulative limits
     * @param limits output limits
     * @param fallback whether a PNG or JPEG still can replace an oversized GIF
     * @return resized animated GIF or the bounded still
     * @throws IOException if input, encoding or output policy fails
     */
    static ProcessedImage process(final byte[] data, final GifDecodeLimits decode,
            final ImageOutputLimits limits, final boolean fallback) throws IOException {
        try (var reader = GifFrameReader.open(data, decode)) {
            final double scale = ImageProcessor.fitScale(reader.width(), reader.height(), limits);
            final int width = Math.max(1, (int) Math.round(reader.width() * scale));
            final int height = Math.max(1, (int) Math.round(reader.height() * scale));
            final GifFrame first = reader.nextFrame();
            final byte[] animated = encode(reader, first, width, height, limits.maxEncodedBytes());
            if (animated != null) {
                return new ProcessedImage(width, height, "image/gif", animated);
            }
            if (fallback) {
                return ImageProcessor.process(first.image(), limits);
            }
            throw new ImageSizeLimitException(limits.maxEncodedBytes());
        }
    }

    /**
     * Encodes only one composed frame at a time; even over budget, validates the unread tail
     * so broken input cannot masquerade as an otherwise successful static fallback.
     *
     * @param reader remaining source frames
     * @param first already decoded first frame
     * @param width resized canvas width
     * @param height resized canvas height
     * @param cap encoded byte limit
     * @return GIF bytes, or null only for valid input that exceeded the cap
     * @throws IOException if the source or encoder is invalid
     */
    private static byte[] encode(final GifFrameReader reader, final GifFrame first,
            final int width, final int height, final int cap) throws IOException {
        final Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("GIF");
        if (!writers.hasNext()) {
            throw new IOException("GIF encoder is unavailable");
        }
        final ImageWriter writer = writers.next();
        final var bytes = new ByteArrayOutputStream();
        try (var output = new ImageProcessor.BoundedImageOutput(bytes, cap)) {
            writer.setOutput(output);
            try {
                writer.prepareWriteSequence(null);
                GifFrame frame = first;
                while (frame != null) {
                    writeFrame(writer, frame, width, height);
                    frame = reader.nextFrame();
                }
                writer.endWriteSequence();
                output.flush();
            } catch (final IOException failure) {
                if (!output.exceeded()) {
                    throw failure;
                }
            }
            if (!output.exceeded()) {
                return withLoop(bytes.toByteArray(), reader.loopCount(), cap);
            }
        } finally {
            writer.dispose();
        }
        while (reader.nextFrame() != null) {
            /*
             * The result cannot fit, but the decoding limits still apply to the entire input.
             */
        }
        return null;
    }

    /**
     * @param writer active GIF sequence writer
     * @param frame source logical-canvas snapshot and encoded delay
     * @param width output width
     * @param height output height
     * @throws IOException if a frame cannot be encoded
     */
    private static void writeFrame(final ImageWriter writer, final GifFrame frame, final int width,
            final int height) throws IOException {
        final var scaled = ImageProcessor.scaleForEncoder(frame.image(), width, height, true);
        final var indexed = index(scaled);
        final var parameters = writer.getDefaultWriteParam();
        /*
         * Normalized output is non-interlaced; decoder compatibility matters even on 1 px rows.
         */
        parameters.setProgressiveMode(ImageWriteParam.MODE_DISABLED);
        final var type = new ImageTypeSpecifier(indexed);
        final var metadata = writer.getDefaultImageMetadata(type, parameters);
        final var tree = (IIOMetadataNode) metadata.getAsTree(METADATA);
        final var control = (IIOMetadataNode) tree.getElementsByTagName(
            "GraphicControlExtension").item(0);
        /*
         * Every output frame covers the full canvas. Restore the initial transparent canvas
         * afterwards, so transparent pixels never leave traces of the preceding full frame.
         * Index zero stays transparent even on frames that happen to be fully opaque.
         */
        control.setAttribute("disposalMethod", "restoreToPrevious");
        control.setAttribute("transparentColorFlag", "TRUE");
        control.setAttribute("transparentColorIndex", "0");
        control.setAttribute("delayTime", Integer.toString(frame.delayMillis() / 10));
        metadata.setFromTree(METADATA, tree);
        writer.writeToSequence(new IIOImage(indexed, null, metadata), parameters);
    }

    /**
     * GIF supports only binary transparency and up to 256 indexes. Preserve exact opaque RGB
     * when it fits; a bounded color cube covers more colorful or newly interpolated frames.
     *
     * @param source resized ARGB frame
     * @return indexed raster reserving index zero for transparency
     */
    private static BufferedImage index(final BufferedImage source) {
        final Map<Integer, Integer> colors = new HashMap<>();
        final int[] entries = new int[256];
        final int[] row = new int[source.getWidth()];
        final byte[] pixels = new byte[source.getWidth() * source.getHeight()];
        int next = 1;
        for (int y = 0; y < source.getHeight(); y++) {
            source.getRGB(0, y, source.getWidth(), 1, row, 0, source.getWidth());
            for (int x = 0; x < row.length; x++) {
                final int argb = row[x];
                if (argb >>> 24 >= 128) {
                    final int rgb = argb & 0x00ffffff;
                    Integer value = colors.get(rgb);
                    if (value == null) {
                        if (next > OPAQUE_COLORS) {
                            return quantize(source, row, pixels);
                        }
                        value = next++;
                        colors.put(rgb, value);
                        entries[value] = rgb;
                    }
                    pixels[y * row.length + x] = value.byteValue();
                }
            }
        }
        return indexed(source, entries, Math.max(2, next), pixels);
    }

    /**
     * @param source resized ARGB frame
     * @param row reusable row buffer
     * @param pixels output palette indices
     * @return indexed frame using a fixed 6 × 7 × 6 RGB cube
     */
    private static BufferedImage quantize(final BufferedImage source, final int[] row,
            final byte[] pixels) {
        final int[] entries = new int[253];
        for (int r = 0; r < 6; r++) {
            for (int g = 0; g < 7; g++) {
                for (int b = 0; b < 6; b++) {
                    entries[1 + (r * 7 + g) * 6 + b] = (r * 51 << 16)
                        | ((g * 255 / 6) << 8) | (b * 51);
                }
            }
        }
        for (int y = 0; y < source.getHeight(); y++) {
            source.getRGB(0, y, source.getWidth(), 1, row, 0, source.getWidth());
            for (int x = 0; x < row.length; x++) {
                final int color = row[x];
                final int r = (((color >>> 16) & 255) * 5 + 127) / 255;
                final int g = (((color >>> 8) & 255) * 6 + 127) / 255;
                final int b = ((color & 255) * 5 + 127) / 255;
                pixels[y * row.length + x] = (byte) (color >>> 24 < 128 ? 0
                    : 1 + (r * 7 + g) * 6 + b);
            }
        }
        return indexed(source, entries, entries.length, pixels);
    }

    /**
     * @param source dimensions of the raster
     * @param entries table of opaque RGB entries except transparent index zero
     * @param size number of used entries
     * @param pixels row-major palette indices
     * @return a GIF writer-compatible indexed image
     */
    private static BufferedImage indexed(final BufferedImage source, final int[] entries,
            final int size, final byte[] pixels) {
        final var model = new IndexColorModel(8, size, entries, 0, false, 0,
            DataBuffer.TYPE_BYTE);
        final var raster = Raster.createInterleavedRaster(
            new DataBufferByte(pixels, pixels.length), source.getWidth(), source.getHeight(),
            source.getWidth(), 1, new int[]{0}, null);
        return new BufferedImage(model, raster, false, null);
    }

    /**
     * Adds the loop extension before the first frame, even if it appeared late in the source.
     * Its bytes count toward the output limit; exact equality still fits.
     *
     * @param data complete sequence without a loop extension
     * @param loops original raw repeat count
     * @param cap encoded byte limit
     * @return final bytes, or null if adding the extension would exceed the cap
     */
    private static byte[] withLoop(final byte[] data, final OptionalInt loops, final int cap) {
        if (loops.isEmpty()) {
            return data;
        }
        if (data.length > cap - LOOP_SIZE) {
            return null;
        }
        final int flags = Byte.toUnsignedInt(data[10]);
        final int firstBlock = 13 + ((flags & 128) != 0 ? 3 * (2 << (flags & 7)) : 0);
        final int repeat = loops.getAsInt();
        final byte[] extension = {0x21, (byte) 0xff, 11, 'N', 'E', 'T', 'S', 'C', 'A', 'P',
            'E', '2', '.', '0', 3, 1, (byte) repeat, (byte) (repeat >>> 8), 0};
        final byte[] normalized = new byte[data.length + LOOP_SIZE];
        System.arraycopy(data, 0, normalized, 0, firstBlock);
        System.arraycopy(extension, 0, normalized, firstBlock, LOOP_SIZE);
        System.arraycopy(data, firstBlock, normalized, firstBlock + LOOP_SIZE,
            data.length - firstBlock);
        return normalized;
    }
}
