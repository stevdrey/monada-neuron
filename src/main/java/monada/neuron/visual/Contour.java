package monada.neuron.visual;

import java.util.Arrays;
import java.util.List;

/**
 * The pixel edge contour of a square mask (contract {@code visual-geometry/1} Sections 3.3 and 4.5): a derived,
 * lossless view of the mask's topology, not a geometry and never a label.
 *
 * <p><b>Topology.</b> Foreground is 8 connected and background 4 connected. Each foreground component has one outer
 * ring; each enclosed background component (a 4 connected background component with no pixel on the raster border;
 * outside the raster is background) has one hole ring. Disjoint components are separate outer rings, and a component
 * inside a hole of another is an outer ring of its own. Where two foreground pixels touch only diagonally the ring
 * touches itself at that corner (Section 4.5, {@link PixelContours}).
 *
 * <p><b>Rings.</b> Vertices are pixel corners divided by the raster size {@code N}, in the unit square, {@code y}
 * down. The foreground is on the right of every edge, so an outer ring has a positive shoelace sum (clockwise on
 * screen) and a hole a negative one. Each ring starts at its minimum {@code (y, x)} vertex and keeps only turning
 * vertices; edges alternate between horizontal and vertical. Ring order: outer rings by start vertex, each followed by
 * its holes by start vertex. An empty mask has no ring.
 *
 * <p><b>Validity.</b> Every {@code Contour} value is the contour of exactly one mask at the smallest raster size
 * {@code N0 <= 64} whose corners hold all its vertices, and of that mask upsampled at every multiple of {@code N0}.
 * The constructor checks it by filling the rings at {@code N0} and tracing the result again: rings that cross,
 * overlap, enclose a hole in no ring, nest outer rings in outer rings, misorder or misassign holes are not the
 * contour of any mask and throw {@link IllegalArgumentException}, like a zero area, non rectilinear or misoriented
 * ring does in {@link Ring}. So {@link #rasterize} never meets an ambiguous contour.
 *
 * @param rings the rings in contract order; copied, never null
 */
public record Contour(List<Ring> rings) {

    private static final PixelContours CONTOURS = new PixelContours();

    /**
     * Checks that the rings are the canonical pixel contour of a mask.
     *
     * @throws IllegalArgumentException for a null list or ring, vertices that are not corners of one raster of at
     *                                  most 64x64, or rings that are not that raster's contour of any mask
     */
    public Contour {
        if (rings == null) {
            throw new IllegalArgumentException("rings must not be null");
        }
        for (Ring ring : rings) {
            if (ring == null) {
                throw new IllegalArgumentException("rings must not hold null");
            }
        }
        rings = List.copyOf(rings);
        int grid = grid(rings);
        if (grid < 0) {
            throw new IllegalArgumentException("the vertices are not pixel corners of one raster of at most 64x64");
        }
        List<Ring> traced = CONTOURS.trace(CONTOURS.fill(CONTOURS.corners(rings, grid), grid));
        if (!traced.equals(rings)) {
            throw new IllegalArgumentException("the rings are not the pixel contour of any mask at size " + grid
                    + " (crossing, overlapping, misoriented, misordered or unassigned rings)");
        }
    }

    /**
     * Traces the contour of a square mask.
     *
     * @return the contour, or {@link VisualRejectionReason#SIZE_UNSUPPORTED} when the mask is not square: vertices
     *         are corners divided by one size {@code N} (Section 4.5)
     * @throws IllegalArgumentException for a null mask
     */
    public static Result<Contour> of(BinaryMask mask) {
        if (mask == null) {
            throw new IllegalArgumentException("mask must not be null");
        }
        if (mask.width() != mask.height()) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        return new Result.Ok<>(new Contour(CONTOURS.trace(mask)));
    }

    /**
     * Fills the rings into an {@code n x n} mask with the center rule. At the size the contour was traced from, the
     * result is that mask exactly; at a multiple of it, the mask upsampled by pixel replication.
     *
     * @return the mask; {@link VisualRejectionReason#SIZE_UNSUPPORTED} for {@code n} outside {@code [1, 64]};
     *         {@link VisualRejectionReason#BELOW_GRID_RESOLUTION} when some vertex is not a pixel corner of an
     *         {@code n x n} raster (the contour of a 64x64 mask at {@code n = 32}, for example), because a pixel
     *         center could then lie on an edge and the center rule would have to break a tie
     */
    public Result<BinaryMask> rasterize(int n) {
        if (n < 1 || n > BinaryMask.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        List<int[]> corners = CONTOURS.corners(rings, n);
        if (corners == null) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.BELOW_GRID_RESOLUTION));
        }
        return new Result.Ok<>(CONTOURS.fill(corners, n));
    }

    /** The number of outer rings: the 8 connected foreground components. */
    public int outerCount() {
        return (int) rings.stream().filter(ring -> !ring.hole()).count();
    }

    /** The number of hole rings: the enclosed 4 connected background components. */
    public int holeCount() {
        return (int) rings.stream().filter(Ring::hole).count();
    }

    /** The smallest raster size whose corners hold every vertex, or {@code -1}; an empty contour gives {@code 1}. */
    private static int grid(List<Ring> rings) {
        for (int n = 1; n <= BinaryMask.MAX_SIZE; n++) {
            if (CONTOURS.corners(rings, n) != null) {
                return n;
            }
        }
        return -1;
    }

    /**
     * One closed ring: vertices {@code (x0, y0, x1, y1, ...)} in the unit square, the closing edge implied.
     *
     * <p>The array is copied in and out; {@link #x(int)} and {@link #y(int)} read without allocating. Equality is on
     * the vertex values and the hole flag.
     *
     * @param xy the interleaved vertices
     * @param hole whether the ring bounds an enclosed background component
     */
    public record Ring(double[] xy, boolean hole) {

        /**
         * Checks one ring on its own.
         *
         * <p>A {@code -0.0} coordinate is stored as {@code +0.0}.
         *
         * @throws IllegalArgumentException for a null array; an odd length or fewer than four vertices; a value that
         *                                  is not finite or outside {@code [0, 1]}; an edge that is not axis aligned
         *                                  or has zero length; two consecutive edges along one axis (a vertex that
         *                                  does not turn); a zero shoelace sum (zero area); a sign that disagrees
         *                                  with {@code hole}; or a first vertex that is not the strict minimum
         *                                  {@code (y, x)} vertex
         */
        public Ring {
            if (xy == null) {
                throw new IllegalArgumentException("xy must not be null");
            }
            xy = xy.clone();
            if (xy.length % 2 != 0 || xy.length < 8) {
                throw new IllegalArgumentException("a ring needs an even number of coordinates and four vertices or "
                        + "more, got " + xy.length + " values");
            }
            for (int i = 0; i < xy.length; i++) {
                if (!(xy[i] >= 0 && xy[i] <= 1)) {
                    throw new IllegalArgumentException("vertex coordinates must be finite and in [0, 1], got " + xy[i]);
                }
                // -0.0 is stored as +0.0, as every visual constructor does (contract Section 3.3).
                xy[i] += 0.0;
            }
            int count = xy.length / 2;
            double twiceArea = 0;
            for (int i = 0; i < count; i++) {
                int j = (i + 1) % count;
                int k = (i + 2) % count;
                boolean horizontal = xy[2 * i + 1] == xy[2 * j + 1];
                boolean vertical = xy[2 * i] == xy[2 * j];
                if (horizontal == vertical) {
                    throw new IllegalArgumentException("edge " + i + " is not axis aligned or has zero length");
                }
                boolean nextHorizontal = xy[2 * j + 1] == xy[2 * k + 1];
                if (horizontal == nextHorizontal) {
                    throw new IllegalArgumentException("vertex " + j + " does not turn: collinear vertices are dropped");
                }
                twiceArea += xy[2 * i] * xy[2 * j + 1] - xy[2 * j] * xy[2 * i + 1];
                if (j != 0 && (xy[2 * j + 1] < xy[1] || (xy[2 * j + 1] == xy[1] && xy[2 * j] <= xy[0]))) {
                    throw new IllegalArgumentException("the ring must start at its unique minimum (y, x) vertex");
                }
            }
            if (twiceArea == 0) {
                throw new IllegalArgumentException("a ring must enclose a nonzero area");
            }
            if ((twiceArea < 0) != hole) {
                throw new IllegalArgumentException(hole
                        ? "a hole ring must have a negative shoelace sum (counterclockwise on screen)"
                        : "an outer ring must have a positive shoelace sum (clockwise on screen)");
            }
        }

        /** A copy of the interleaved vertices. */
        @Override
        public double[] xy() {
            return xy.clone();
        }

        /** The number of vertices. */
        public int vertexCount() {
            return xy.length / 2;
        }

        /** The {@code x} coordinate of vertex {@code i}. */
        public double x(int i) {
            return xy[2 * i];
        }

        /** The {@code y} coordinate of vertex {@code i}. */
        public double y(int i) {
            return xy[2 * i + 1];
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Ring ring && hole == ring.hole && Arrays.equals(xy, ring.xy);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(xy) + Boolean.hashCode(hole);
        }

        @Override
        public String toString() {
            return "Ring[" + (hole ? "hole" : "outer") + ", " + vertexCount() + " vertices, start (" + xy[0] + ", "
                    + xy[1] + ")]";
        }
    }
}
