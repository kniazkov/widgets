/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.images;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Objects;
import java.util.OptionalInt;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Sequential GIF decoder with a bounded compositor. Not thread-safe.
 * Only one logical canvas is retained between calls; frame snapshots are owned by the caller.
 */
public final class GifFrameReader implements AutoCloseable {
    /**
     * GIF image descriptor marker.
     */
    private static final int IMAGE = 0x2c;
    /**
     * GIF extension introducer.
     */
    private static final int EXTENSION = 0x21;
    /**
     * GIF end-of-stream marker.
     */
    private static final int TRAILER = 0x3b;
    /**
     * GIF disposal code for restoring background.
     */
    private static final int BACKGROUND = 2;
    /**
     * GIF disposal code for restoring the frame's previous pixels.
     */
    private static final int PREVIOUS = 3;

    /**
     * Validated global logical width.
     */
    private final int width;
    /**
     * Validated global logical height.
     */
    private final int height;
    /**
     * Validated number of canvas pixels.
     */
    private final long pixels;
    /**
     * Decode policy for one animation pass.
     */
    private final GifDecodeLimits limits;
    /**
     * Packed logical-screen flags.
     */
    private final int screenFlags;
    /**
     * Logical background color table index.
     */
    private final int backgroundIndex;
    /**
     * First byte after the optional global palette.
     */
    private final int paletteEnd;
    /**
     * A validated private copy of the encoded source, released on close.
     */
    private byte[] data;
    /**
     * Current source offset.
     */
    private int offset;
    /**
     * Number of frames already returned.
     */
    private int frames;
    /**
     * Remaining cumulative canvas and frame pixel budget.
     */
    private long remaining;
    /**
     * Raw Netscape loop count, absent until such an extension is read.
     */
    private OptionalInt loops = OptionalInt.empty();
    /**
     * Control for the next image descriptor.
     */
    private Control control = new Control(0, -1, 0);
    /**
     * Mutable logical display canvas, allocated only when the first frame is read.
     */
    private BufferedImage canvas;

    /**
     * Reads and validates the header and extensions up to the first image descriptor.
     * @param source encoded GIF
     * @param limits limits for one sequential pass
     * @throws IOException if the input, logical screen or leading blocks are invalid
     */
    private GifFrameReader(final byte[] source, final GifDecodeLimits limits) throws IOException {
        this.limits = limits;
        limits.imageLimits().checkEncoded(source.length);
        this.data = source.clone();
        final String header = this.ascii(6);
        if (!"GIF87a".equals(header) && !"GIF89a".equals(header)) {
            throw new IOException("Invalid GIF signature");
        }
        this.width = this.word();
        this.height = this.word();
        this.pixels = limits.imageLimits().checkDimensions(this.width, this.height);
        this.screenFlags = this.read();
        this.backgroundIndex = this.read();
        this.read();
        this.skip(paletteBytes(this.screenFlags));
        this.paletteEnd = this.offset;
        this.remaining = limits.maxFramePixels();
        this.readExtensions();
        if (this.peek() != IMAGE) {
            throw new IOException("GIF has no image");
        }
    }

    /**
     * Opens a GIF without reading or composing any raster.
     * @param data encoded GIF bytes
     * @param limits input, workspace and cumulative animation limits
     * @return sequential frame reader, to be closed by the caller
     * @throws IOException if the GIF header or leading blocks are invalid
     */
    public static GifFrameReader open(final byte[] data, final GifDecodeLimits limits)
            throws IOException {
        return new GifFrameReader(Objects.requireNonNull(data, "data"),
            Objects.requireNonNull(limits, "limits"));
    }

    /**
     * @return logical canvas width
     */
    public int width() {
        return this.width;
    }

    /**
     * @return logical canvas height
     */
    public int height() {
        return this.height;
    }

    /**
     * Returns the first recognized Netscape/ANIMEXTS repeat count read so far.
     * A value of zero means infinite repetition; absent means there is no known repeat extension.
     * The decoder itself always reads just one pass.
     * @return encoded repeat count, without normalization
     */
    public OptionalInt loopCount() {
        return this.loops;
    }

    /**
     * Decodes the next frame before applying its disposal to prepare for the following one.
     * On end of input or a decoding error, owned resources are released immediately.
     * @return full logical canvas snapshot, or null at end or after close
     * @throws IOException if the next frame or its framing is invalid or a limit is exceeded
     */
    public GifFrame nextFrame() throws IOException {
        if (this.data == null) {
            return null;
        }
        try {
            this.readExtensions();
            final int marker = this.read();
            if (marker == TRAILER) {
                this.close();
                return null;
            }
            if (marker != IMAGE) {
                throw new IOException("Invalid GIF block");
            }
            final GifFrame frame = this.decodeFrame();
            this.control = new Control(0, -1, 0);
            this.frames++;
            return frame;
        } catch (final IOException | RuntimeException error) {
            this.close();
            throw error;
        }
    }

    /**
     * Releases reader-owned encoded and raster buffers even when only a preview was requested.
     */
    @Override
    public void close() {
        this.data = null;
        this.canvas = null;
    }

    /**
     * Reads the current rectangular frame and composites it onto the logical canvas.
     * @return displayed canvas before the current frame's disposal
     * @throws IOException if frame data or geometry is invalid
     */
    private GifFrame decodeFrame() throws IOException {
        final int left = this.word();
        final int top = this.word();
        final int w = this.word();
        final int h = this.word();
        final int flags = this.read();
        final long framePixels = this.limits.imageLimits().checkDimensions(w, h);
        if (left + w > this.width || top + h > this.height) {
            throw new IOException("GIF frame lies outside the logical screen");
        }
        if (framePixels > this.limits.imageLimits().workingPixels() - this.pixels) {
            throw new IOException("GIF raster workspace limit exceeded");
        }
        if (this.frames >= this.limits.maxFrames() || this.pixels > this.remaining
                || framePixels > this.remaining - this.pixels) {
            throw new IOException("GIF cumulative processing limit exceeded");
        }
        this.remaining -= this.pixels + framePixels;

        final int start = this.offset;
        final int localPalette = paletteBytes(flags);
        final int globalPalette = this.paletteEnd - 13;
        if (localPalette == 0 && globalPalette == 0) {
            throw new IOException("GIF frame has no color table");
        }
        final int colors = (localPalette == 0 ? globalPalette : localPalette) / 3;
        if (this.control.transparent() >= colors) {
            throw new IOException("GIF transparent color index exceeds its table");
        }
        this.skip(localPalette);
        final int codeSize = this.read();
        if (codeSize < 2 || codeSize > 8 || this.peek() == 0) {
            throw new IOException("Invalid GIF image data header");
        }
        this.skipBlocks();
        final BufferedImage rectangle = this.decodeRectangle(w, h, flags, start);

        final int background = this.background(localPalette != 0);
        if (this.canvas == null) {
            this.canvas = new BufferedImage(this.width, this.height, BufferedImage.TYPE_INT_ARGB);
            this.fill(0, 0, this.width, this.height, background);
        }
        final int[] prior = this.control.disposal() == PREVIOUS
            ? this.canvas.getRGB(left, top, w, h, null, 0, w) : null;
        final Graphics2D g = this.canvas.createGraphics();
        try {
            g.drawImage(rectangle, left, top, null);
        } finally {
            g.dispose();
        }
        final BufferedImage displayed = new BufferedImage(this.canvas.getColorModel(),
            this.canvas.copyData(null), this.canvas.isAlphaPremultiplied(), null);
        if (prior != null) {
            this.canvas.setRGB(left, top, w, h, prior, 0, w);
        } else if (this.control.disposal() == BACKGROUND) {
            this.fill(left, top, w, h, background);
        }
        return new GifFrame(displayed, this.control.delay() * 10);
    }

    /**
     * Feeds a validated standalone rectangle, without offsets, to the JDK's LZW decoder.
     * Avoids ImageIO indexing/cache across the animation and ignores no stream-framing errors.
     * @param width frame width
     * @param height frame height
     * @param flags frame palette/interlace flags
     * @param start start of local palette or image data
     * @return decoded rectangular pixels
     * @throws IOException if the GIF reader is unavailable or rejects the frame
     */
    private BufferedImage decodeRectangle(final int width, final int height, final int flags,
            final int start) throws IOException {
        final ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        encoded.writeBytes("GIF89a".getBytes(StandardCharsets.US_ASCII));
        writeWord(encoded, width);
        writeWord(encoded, height);
        encoded.write(this.screenFlags);
        encoded.write(this.backgroundIndex);
        encoded.write(0);
        encoded.write(this.data, 13, this.paletteEnd - 13);
        if (this.control.transparent() >= 0) {
            encoded.writeBytes(new byte[]{EXTENSION, (byte) 0xf9, 4, 1, 0, 0,
                (byte) this.control.transparent(), 0});
        }
        encoded.write(IMAGE);
        writeWord(encoded, 0);
        writeWord(encoded, 0);
        writeWord(encoded, width);
        writeWord(encoded, height);
        encoded.write(flags);
        encoded.write(this.data, start, this.offset - start);
        encoded.write(TRAILER);

        final Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("GIF");
        if (!readers.hasNext()) {
            throw new IOException("GIF decoder is unavailable");
        }
        final ImageReader reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(
                new ByteArrayInputStream(encoded.toByteArray()))) {
            final boolean[] warning = {false};
            reader.addIIOReadWarningListener((owner, message) -> warning[0] = true);
            reader.setInput(input, true, true);
            final BufferedImage image = reader.read(0);
            if (warning[0] || image.getWidth() != width || image.getHeight() != height) {
                throw new IOException("Invalid GIF image data");
            }
            return image;
        } finally {
            reader.dispose();
        }
    }

    /**
     * @param localPalette whether the current frame has its own palette
     * @return the logical background, transparent if not defined or masked by the frame
     */
    private int background(final boolean localPalette) {
        final int color = 13 + this.backgroundIndex * 3;
        if (color + 2 >= this.paletteEnd || (!localPalette
                && this.control.transparent() == this.backgroundIndex)) {
            return 0;
        }
        return 0xff000000 | (Byte.toUnsignedInt(this.data[color]) << 16)
            | (Byte.toUnsignedInt(this.data[color + 1]) << 8)
            | Byte.toUnsignedInt(this.data[color + 2]);
    }

    /**
     * Replaces, rather than alpha-blends, a rectangle including transparent background.
     * @param x left coordinate
     * @param y top coordinate
     * @param w width
     * @param h height
     * @param argb replacement color
     */
    private void fill(final int x, final int y, final int w, final int h, final int argb) {
        final Graphics2D graphics = this.canvas.createGraphics();
        try {
            graphics.setComposite(AlphaComposite.Src);
            graphics.setColor(new Color(argb, true));
            graphics.fillRect(x, y, w, h);
        } finally {
            graphics.dispose();
        }
    }

    /**
     * Reads or skips extensions before the next image or trailer.
     * @throws IOException if an extension is truncated or invalid
     */
    private void readExtensions() throws IOException {
        while (this.peek() == EXTENSION) {
            this.read();
            switch (this.read()) {
                case 0xf9 -> {
                    if (this.read() != 4) {
                        throw new IOException("Invalid GIF graphics control length");
                    }
                    final int flags = this.read();
                    final int delay = this.word();
                    final int color = this.read();
                    final int disposal = (flags >>> 2) & 7;
                    if (this.read() != 0 || disposal > PREVIOUS) {
                        throw new IOException("Invalid GIF graphics control block");
                    }
                    this.control = new Control(delay, (flags & 1) == 1 ? color : -1, disposal);
                }
                case 0xff -> this.readApplication();
                case 0x01 -> throw new IOException("GIF Plain Text blocks are not supported");
                default -> this.skipBlocks();
            }
        }
    }

    /**
     * Reads standard repeat metadata, skipping unrelated application sub-blocks.
     * @throws IOException if an application or repeat block is truncated or invalid
     */
    private void readApplication() throws IOException {
        if (this.read() != 11) {
            throw new IOException("Invalid GIF application extension length");
        }
        final String identifier = this.ascii(11);
        if (this.loops.isEmpty()
                && ("NETSCAPE2.0".equals(identifier) || "ANIMEXTS1.0".equals(identifier))) {
            if (this.read() != 3 || this.read() != 1) {
                throw new IOException("Invalid GIF looping extension");
            }
            this.loops = OptionalInt.of(this.word());
        }
        this.skipBlocks();
    }

    /**
     * Skips zero-terminated variable-length blocks without materializing another buffer.
     * @throws IOException if a block is truncated
     */
    private void skipBlocks() throws IOException {
        int length = this.read();
        while (length != 0) {
            this.skip(length);
            length = this.read();
        }
    }

    /**
     * @return unsigned next byte without consuming
     * @throws EOFException if there is no next byte
     */
    private int peek() throws EOFException {
        if (this.offset >= this.data.length) {
            throw new EOFException("Truncated GIF stream");
        }
        return Byte.toUnsignedInt(this.data[this.offset]);
    }

    /**
     * @return unsigned next byte
     * @throws EOFException if there is no next byte
     */
    private int read() throws EOFException {
        final int value = this.peek();
        this.offset++;
        return value;
    }

    /**
     * @return unsigned little-endian 16-bit value
     * @throws EOFException if the value is truncated
     */
    private int word() throws EOFException {
        return this.read() | (this.read() << 8);
    }

    /**
     * @param count fixed printable field length
     * @return decoded identifier
     * @throws EOFException if the identifier is truncated
     */
    private String ascii(final int count) throws EOFException {
        final int begin = this.offset;
        this.skip(count);
        return new String(this.data, begin, count, StandardCharsets.US_ASCII);
    }

    /**
     * @param count number of bytes to skip
     * @throws EOFException if the region is truncated
     */
    private void skip(final int count) throws EOFException {
        if (count > this.data.length - this.offset) {
            throw new EOFException("Truncated GIF stream");
        }
        this.offset += count;
    }

    /**
     * @param flags GIF packed descriptor flags
     * @return optional palette size in bytes
     */
    private static int paletteBytes(final int flags) {
        return (flags & 0x80) != 0 ? 3 * (2 << (flags & 7)) : 0;
    }

    /**
     * @param output frame buffer
     * @param value unsigned 16-bit value
     */
    private static void writeWord(final ByteArrayOutputStream output, final int value) {
        output.write(value);
        output.write(value >>> 8);
    }

    /**
     * Graphics control applying only to the next image.
     *
     * @param delay encoded delay in hundredths of a second
     * @param transparent transparent palette index, or -1
     * @param disposal encoded disposal (0 through 3)
     */
    private record Control(int delay, int transparent, int disposal) {
    }
}
