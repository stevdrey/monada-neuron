// ABOUTME: The single public render path of the visual package: a shape instance to an n x n binary mask (issue #146).
// ABOUTME: Owns the size check and the two pixel rule, and wraps the package private center rule rasterizer core.
package monada.neuron.visual;

/**
 * Renders a {@link ShapeInstance} analytically (contract {@code visual-geometry/1} Sections 4.3 and 4.4): every pixel
 * center is mapped through the inverse pose and tested on the canonical primitive. Every pixel decision is the one
 * {@link CenterRuleRasterizer} makes; a center that lands outside the shape, or a shape that lies outside the raster,
 * is background, so an instance that crosses an edge is clipped there.
 *
 * <p>Stateless and safe to share across threads. The scan is the full {@code n x n} raster.
 */
public final class InstanceRasterizer {

    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    public InstanceRasterizer() {
    }

    /**
     * Renders {@code instance} at {@code n x n}.
     *
     * @return the complete mask, empty when the instance lies wholly outside the raster; first match wins among
     *         {@link VisualRejectionReason#SIZE_UNSUPPORTED} for {@code n} outside {@code [1, 64]} and
     *         {@link VisualRejectionReason#TRANSFORM_OUT_OF_RANGE} when the smaller side of the canonical box times
     *         the scale times {@code n} is below two pixels (Section 4.3)
     * @throws IllegalArgumentException when {@code instance} is null
     */
    public Result<BinaryMask> render(ShapeInstance instance, int n) {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        if (n < 1 || n > BinaryMask.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        if (!rendersAtLeastTwoPixels(instance.geometry(), instance.transform(), n)) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE));
        }
        return new Result.Ok<>(rasterizer.render(instance.geometry().primitive(), instance.transform(), n));
    }

    /** The two pixel rule of Section 4.3 on the smaller side of the canonical bounding box. */
    static boolean rendersAtLeastTwoPixels(VisualGeometry geometry, Transform2D pose, int n) {
        return smallerSide(geometry) * pose.scale() * n >= 2;
    }

    /**
     * The smallest pose scale that passes {@link #rendersAtLeastTwoPixels}, so a pose search bounded below by it
     * never settles on a pose the two pixel rule then discards.
     */
    static double minimumScale(VisualGeometry geometry, int n) {
        double smaller = smallerSide(geometry);
        double scale = 2 / (smaller * n);
        while (smaller * scale * n < 2) {
            scale = Math.nextUp(scale);
        }
        return scale;
    }

    /**
     * The smaller side of the canonical bounding box. {@link #render} derives it per call on purpose and does not
     * read {@link VisualGeometry#smallerSide()}: with the cached value, a loop over mixed geometries measured about
     * 44% slower (ShapeInstanceReuseBenchmark.rasterPerInstance, issue #150), because the JIT lost the type of the
     * primitive that this switch establishes ahead of the scan.
     */
    static double smallerSide(VisualGeometry geometry) {
        BoundingBox box = switch (geometry.primitive()) {
            case Composite composite -> {
                BoundingBox union = BoundingBox.of(composite.parts().getFirst());
                for (ShapePrimitive part : composite.parts()) {
                    union = union.union(BoundingBox.of(part));
                }
                yield union;
            }
            case ShapePrimitive primitive -> BoundingBox.of(primitive);
        };
        return Math.min(box.maxX() - box.minX(), box.maxY() - box.minY());
    }
}
