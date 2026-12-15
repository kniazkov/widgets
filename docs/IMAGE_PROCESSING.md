# Bounded output for static images

Use `ImageProcessor.decodeStatic` to decode JPEG, PNG or HEIC by file content.
A filename extension or the upload's MIME hint is not authoritative. The
existing `ImageDecodeLimits` policy applies, and JPEG EXIF orientation is
applied before taking any output measurements.

Decode once and create two independently bounded versions of the same raster:

```java
final var raster = ImageProcessor.decodeStatic(bytes, ImageDecodeLimits.defaults());
final var main = ImageProcessor.process(raster, new ImageOutputLimits(1024, 1024, 1000000));
final var thumbnail = ImageProcessor.process(raster, new ImageOutputLimits(300, 300, 50000));
```

This raster overload selects PNG for pixels with transparency and JPEG
otherwise. The convenience overload `processStatic(bytes, decodeLimits,
outputLimits)` also preserves a PNG input's file type even when it is opaque;
HEIC is always converted to a browser-readable format. Returned data is freshly
encoded; source metadata is not copied. Use `width()`, `height()` and
`contentType()` for the actual result and `encodedSize()` for the exact byte
count. `data()` returns a defensive copy.

Each result keeps its source aspect ratio up to pixel rounding and never
enlarges the source. When encoding reaches the byte limit, the processor tries
a fixed JPEG quality ladder and a bounded number of progressively smaller
rasters; PNG retains transparency and uses size reduction. A non-fitting result
raises `ImageSizeLimitException` rather than returning an oversized file.
Input and other processing failures remain `IOException`. The output cap is not
a bound on total decoded memory; keep the decode policy and upload worker budget.
Animated GIF handling is not part of this static API. The existing
`resizeToFit` overloads are unchanged.

```bash
./run.sh com.kniazkov.widgets.example.StaticImageProcessingExample 18488
```

Open `http://localhost:18488`, choose an image and compare the two file sizes
with their natural sizes in the browser. The demo displays the actual encoded
bytes without a second encode. Input data is not persisted.

## Sequential GIF decoding

`GifFrameReader` handles GIF87a and GIF89a raster frames, separately from
the existing `ImageLoader.load` first-image behavior. It yields complete
logical-canvas ARGB snapshots, honoring frame offsets, local color tables,
interlacing, transparent pixels, and disposal to background or previous
contents. It neither writes animated GIFs nor renders GIF Plain Text blocks.

```java
try (var reader = GifFrameReader.open(gifBytes, GifDecodeLimits.defaults())) {
    final var first = reader.nextFrame();
    if (first != null) {
        usePreview(first.image(), first.delayMillis());
    }
} // remaining frames were never decoded
```

For all frames, repeat until `nextFrame()` returns null. A returned image
is the caller's independent snapshot. Do not retain all results if memory
matters. Delay is the encoded value in milliseconds; zero is not clamped.
`loopCount()` returns the raw repeat count read so far (0 for infinite, empty
if none has been read). Loop metadata never causes repeat decoding. A leading
loop extension is available on opening; a later one is reported once read.
Undefined logical background, or a background index masked by the current
frame's global transparent index, is transparent.

In addition to the existing encoded, dimension and working-memory estimates,
`GifDecodeLimits` bounds frame count and the cumulative sum of each frame's
logical canvas and rectangle pixels. Limit or corruption errors are reported
as `IOException`. The current reader cannot resume after failure; it releases
its buffers. Open a new reader to decode a different input.

```bash
./run.sh com.kniazkov.widgets.example.GifFrameDecodingExample example.gif
./run.sh com.kniazkov.widgets.example.GifFrameDecodingExample example.gif --first
```

## Bounded animated GIF output

`ImageProcessor.processGif` uses that forward reader and writes one resized
composited frame at a time. It preserves aspect ratio, sequence timing and
repeat metadata. It respects independent width, height and byte ceilings
without enlarging. GIF has binary transparency and a limited palette; colors
introduced by interpolation may be quantized.

```java
final var input = GifDecodeLimits.defaults();
try {
    final var result = ImageProcessor.processGif(gifBytes, input,
        new ImageOutputLimits(1024, 1024, byteLimit), true);
    if ("image/gif".equals(result.contentType())) {
        publishAnimation(result);
    } else {
        publishStill(result); // a PNG or JPEG containing the first frame
    }
} catch (ImageSizeLimitException noOutputFits) {
    reportOutputBudgetExceeded();
} catch (IOException invalidInputOrEncoderFailure) {
    reportProcessingFailure(invalidInputOrEncoderFailure);
}
```

With a generous byte limit the result is GIF; a lower limit can return the
static first frame, compressed or reduced further by the static image policy.
An animation exactly equal to the byte limit still fits. Pass `false` when
the caller requires GIF and prefers an explicit size error to a still.
The source is still validated to the end after an animation exceeds the
cap, so malformed GIFs do not get silently published as stills.

```bash
./run.sh com.kniazkov.widgets.example.GifResizeExample example.gif generous 1000000
./run.sh com.kniazkov.widgets.example.GifResizeExample example.gif tighter 50000
```

The example chooses the extension from the actual MIME type. Depending on
the GIF, the smaller example budget may still fit the GIF or may be too small
for either version; inspect the reported type and size.
