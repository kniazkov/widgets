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
