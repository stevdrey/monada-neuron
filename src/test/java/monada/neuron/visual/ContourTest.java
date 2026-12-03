package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;

import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.rejection;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Issue #145: {@link Contour} topology, ring conventions, round trips and rejections (contract Section 4.5). */
class ContourTest {

    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    @Test
    void anEmptyMaskHasNoRingAndRasterizesEmptyAtEverySize() {
        Contour contour = ok(Contour.of(MaskArt.parse("...", "...", "...")));

        assertAll(
                () -> assertEquals(List.of(), contour.rings()),
                () -> assertEquals(0, contour.outerCount()),
                () -> assertEquals(0, ok(contour.rasterize(3)).cardinality()),
                () -> assertEquals(0, ok(contour.rasterize(64)).cardinality()));
    }

    @Test
    void aFullMaskIsOneOuterRingAlongTheRasterBorder() {
        Contour contour = ok(Contour.of(MaskArt.parse("####", "####", "####", "####")));

        assertEquals(List.of(ring(false, 1, 0, 0, 1, 0, 1, 1, 0, 1)), contour.rings());
        assertEquals(16, ok(contour.rasterize(4)).cardinality());
    }

    @Test
    void anOuterRingRunsClockwiseOnScreenFromItsTopLeftCornerWithTurningVerticesOnly() {
        Contour contour = ok(Contour.of(MaskArt.parse(
                ".....",
                ".###.",
                ".#...",
                ".....",
                ".....")));

        assertEquals(List.of(ring(false, 5, 1, 1, 4, 1, 4, 2, 2, 2, 2, 3, 1, 3)), contour.rings());
    }

    @Test
    void anEnclosedBackgroundComponentIsAHoleRingCounterclockwiseOnScreenAfterItsOuterRing() {
        Contour contour = ok(Contour.of(MaskArt.parse(
                "#####",
                "#####",
                "##.##",
                "#####",
                "#####")));

        assertAll(
                () -> assertEquals(List.of(ring(false, 5, 0, 0, 5, 0, 5, 5, 0, 5), ring(true, 5, 2, 2, 2, 3, 3, 3, 3, 2)),
                        contour.rings()),
                () -> assertEquals(1, contour.outerCount()),
                () -> assertEquals(1, contour.holeCount()));
    }

    @Test
    void backgroundThatTouchesTheBorderIsOpenNotAHole() {
        Contour notch = ok(Contour.of(MaskArt.parse(
                "##.##",
                "##.##",
                "#####",
                ".....",
                ".....")));

        assertEquals(List.of(ring(false, 5, 0, 0, 2, 0, 2, 2, 3, 2, 3, 0, 5, 0, 5, 3, 0, 3)), notch.rings());
    }

    @Test
    void diagonallyTouchingForegroundIsOneRingThatTouchesItselfAtTheSaddle() {
        Contour main = ok(Contour.of(MaskArt.parse("#.", ".#")));
        Contour anti = ok(Contour.of(MaskArt.parse(".#", "#.")));

        assertAll(
                () -> assertEquals(List.of(ring(false, 2, 0, 0, 1, 0, 1, 1, 2, 1, 2, 2, 1, 2, 1, 1, 0, 1)),
                        main.rings()),
                () -> assertEquals(List.of(ring(false, 2, 1, 0, 2, 0, 2, 1, 1, 1, 1, 2, 0, 2, 0, 1, 1, 1)),
                        anti.rings()),
                () -> assertEquals(MaskArt.art("#.", ".#"), MaskArt.render(ok(main.rasterize(2)))),
                () -> assertEquals(MaskArt.art(".#", "#."), MaskArt.render(ok(anti.rasterize(2)))));
    }

    @Test
    void diagonallyTouchingBackgroundIsTwoHolesBecauseBackgroundIsFourConnected() {
        BinaryMask mask = MaskArt.parse(
                "####",
                "#.##",
                "##.#",
                "####");
        Contour contour = ok(Contour.of(mask));

        assertAll(
                () -> assertEquals(1, contour.outerCount()),
                () -> assertEquals(2, contour.holeCount()),
                () -> assertEquals(ring(true, 4, 1, 1, 1, 2, 2, 2, 2, 1), contour.rings().get(1)),
                () -> assertEquals(ring(true, 4, 2, 2, 2, 3, 3, 3, 3, 2), contour.rings().get(2)),
                () -> assertEquals(mask, ok(contour.rasterize(4))));
    }

    @Test
    void outerRingsAreOrderedByStartVertexEachFollowedByItsOwnHoles() {
        Contour contour = ok(Contour.of(MaskArt.parse(
                "....###",
                "....#.#",
                "....###",
                "###....",
                "#.#.#..",
                "###....",
                ".......")));

        // Outer rings by start (y, x): the top right frame (y 0), then the left frame (y 3), then the island (y 4).
        assertAll(
                () -> assertEquals(5, contour.rings().size()),
                () -> assertEquals(ring(false, 7, 4, 0, 7, 0, 7, 3, 4, 3), contour.rings().get(0)),
                () -> assertEquals(ring(true, 7, 5, 1, 5, 2, 6, 2, 6, 1), contour.rings().get(1)),
                () -> assertEquals(ring(false, 7, 0, 3, 3, 3, 3, 6, 0, 6), contour.rings().get(2)),
                () -> assertEquals(ring(true, 7, 1, 4, 1, 5, 2, 5, 2, 4), contour.rings().get(3)),
                () -> assertEquals(ring(false, 7, 4, 4, 5, 4, 5, 5, 4, 5), contour.rings().get(4)));
    }

    @Test
    void aComponentInsideAHoleIsAnOuterRingOfItsOwnAfterTheHoleItSitsIn() {
        Contour contour = ok(Contour.of(MaskArt.parse(
                "#####",
                "#...#",
                "#.#.#",
                "#...#",
                "#####")));

        assertAll(
                () -> assertEquals(List.of(false, true, false), contour.rings().stream().map(Contour.Ring::hole).toList()),
                () -> assertEquals(ring(false, 5, 2, 2, 3, 2, 3, 3, 2, 3), contour.rings().get(2)));
    }

    @Test
    void contractShapesReconstructExactlyWithTheirTopologyAtThirtyTwoAndSixtyFour() {
        record Case(ShapePrimitive shape, int outer, int holes) {
        }
        List<Case> cases = List.of(
                new Case(VisualFixtures.CIRCLE, 1, 0),
                new Case(VisualFixtures.SQUARE, 1, 0),
                new Case(VisualFixtures.T1, 1, 0),
                new Case(VisualFixtures.T3, 1, 0),
                new Case(VisualFixtures.DUCK, 1, 0),
                new Case(VisualFixtures.RING, 1, 1),
                new Case(VisualFixtures.SQUARE_FRAME, 1, 1),
                new Case(VisualFixtures.T1_FRAME_14, 1, 1),
                new Case(VisualFixtures.TWO_CIRCLES_12, 2, 0),
                new Case(VisualFixtures.NOTCH, 1, 0),
                new Case(VisualFixtures.L_SHAPE, 1, 0));
        for (Case c : cases) {
            for (int n : new int[] {32, 64}) {
                BinaryMask mask = rasterizer.render(c.shape(), new Transform2D(0, 0, 0.75, 0.3), n);
                Contour contour = ok(Contour.of(mask));
                String label = c.shape() + " at " + n;
                assertAll(label,
                        () -> assertEquals(mask, ok(contour.rasterize(n))),
                        () -> assertEquals(c.outer(), contour.outerCount()),
                        () -> assertEquals(c.holes(), contour.holeCount()),
                        () -> assertEquals(new MaskTopology(c.outer(), c.holes()), MaskTopology.of(mask)));
            }
        }
    }

    @Test
    void randomMasksOfEverySizeRoundTripAndMatchAnIndependentFloodFill() {
        SplittableRandom random = new SplittableRandom(145);
        for (int n = 1; n <= 64; n++) {
            for (int density : new int[] {1, 2, 3}) {
                BinaryMask mask = random(random, n, density);
                Contour contour = ok(Contour.of(mask));
                MaskTopology topology = MaskTopology.of(mask);
                int size = n;
                assertAll("n " + n + ", density " + density,
                        () -> assertEquals(mask, ok(contour.rasterize(size))),
                        () -> assertEquals(topology.components(), contour.outerCount()),
                        () -> assertEquals(topology.holes(), contour.holeCount()),
                        () -> assertEquals(contour, new Contour(contour.rings())));
            }
        }
    }

    @Test
    void aContourRasterizesAtEveryMultipleOfItsSizeAsTheUpsampledMaskAndUpsamplingKeepsTheContour() {
        SplittableRandom random = new SplittableRandom(1450);
        for (int n : new int[] {1, 3, 7, 16, 21, 32}) {
            BinaryMask mask = random(random, n, 2);
            Contour contour = ok(Contour.of(mask));
            for (int factor = 2; n * factor <= 64; factor++) {
                BinaryMask upsampled = upsample(mask, factor);
                int size = n * factor;
                assertAll("n " + n + ", factor " + factor,
                        () -> assertEquals(upsampled, ok(contour.rasterize(size))),
                        () -> assertEquals(contour, ok(Contour.of(upsampled))));
            }
        }
    }

    @Test
    void verticesAreCornersDividedByTheSizeExactlyEvenWhereTheProductRoundsAway() {
        long[] words = new long[(49 * 49 + 63) >>> 6];
        words[0] = 1L;
        Contour contour = ok(Contour.of(ok(BinaryMask.of(49, 49, words))));

        assertAll(
                () -> assertEquals(1.0 / 49, contour.rings().getFirst().x(1)),
                () -> assertTrue((1.0 / 49) * 49 != 1.0, "the case this test exists for"),
                () -> assertEquals(1, ok(contour.rasterize(49)).cardinality()));
    }

    @Test
    void sizesOutsideTheCapsAndVerticesOffTheTargetGridAreTypedRejections() {
        Contour fine = ok(Contour.of(MaskArt.parse("#.", "..")));

        assertAll(
                () -> assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                        rejection(Contour.of(MaskArt.parse("##.", "...")))),
                () -> assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(fine.rasterize(0))),
                () -> assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(fine.rasterize(-2))),
                () -> assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(fine.rasterize(66))),
                () -> assertEquals(VisualRejectionReason.BELOW_GRID_RESOLUTION, rejection(fine.rasterize(3))),
                () -> assertEquals(VisualRejectionReason.BELOW_GRID_RESOLUTION, rejection(fine.rasterize(1))),
                () -> assertThrows(IllegalArgumentException.class, () -> Contour.of(null)));
    }

    @Test
    void malformedRingsThrowWithTheReason() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(null, false)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 1, 0, 1}, false)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 1, 0, 1, 1}, false)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, Double.NaN, 0, 1, 1, 0, 1}, false)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 2, 0, 2, 1, 0, 1}, false)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 1, 0.5, 1, 1, 0, 1}, false), "diagonal edge"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 0.5, 0, 1, 0, 1, 1, 0, 1, 0, 0.5}, false), "collinear vertex"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 0, 1, 1, 1, 1, 0}, false), "counterclockwise outer"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {0, 0, 1, 0, 1, 1, 0, 1}, true), "clockwise hole"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(new double[] {1, 0, 1, 1, 0, 1, 0, 0}, false), "start not minimum"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour.Ring(
                        new double[] {0, 0, 1, 0, 1, 1, 0, 1, 0, 0, 1, 0, 1, 1, 0, 1}, false), "start visited twice"));
    }

    @Test
    void aNegativeZeroCoordinateIsStoredAsPositiveZero() {
        Contour.Ring ring = new Contour.Ring(new double[] {-0.0, -0.0, 1, -0.0, 1, 1, -0.0, 1}, false);

        assertAll(
                () -> assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(ring.x(0))),
                () -> assertEquals(ring, new Contour.Ring(new double[] {0, 0, 1, 0, 1, 1, 0, 1}, false)),
                () -> assertEquals(List.of(ring), new Contour(List.of(ring)).rings()));
    }

    @Test
    void aZeroAreaRingThrows() {
        // Clockwise around one square and counterclockwise around the next: rectilinear, turning, signed area 0.
        double[] bowtie = {0, 0, 0.5, 0, 0.5, 1, 1, 1, 1, 0.5, 0, 0.5};

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Contour.Ring(bowtie, false));
        assertTrue(thrown.getMessage().contains("nonzero area"), thrown.getMessage());
    }

    @Test
    void ringsThatAreNotThePixelContourOfAnyMaskThrow() {
        Contour.Ring left = ring(false, 5, 0, 0, 3, 0, 3, 3, 0, 3);
        Contour.Ring overlapping = ring(false, 5, 1, 1, 4, 1, 4, 4, 1, 4);
        Contour.Ring hole = ring(true, 5, 1, 1, 1, 2, 2, 2, 2, 1);
        Contour.Ring later = ring(false, 5, 4, 4, 5, 4, 5, 5, 4, 5);
        // The two single pixels of a diagonal pair, traced as if foreground were 4 connected: not the contract's ring.
        Contour.Ring topLeft = ring(false, 2, 0, 0, 1, 0, 1, 1, 0, 1);
        Contour.Ring bottomRight = ring(false, 2, 1, 1, 2, 1, 2, 2, 1, 2);
        Contour.Ring offGrid = new Contour.Ring(new double[] {0, 0, 1.0 / 65, 0, 1.0 / 65, 1, 0, 1}, false);

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(List.of(left, overlapping)), "overlap"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(List.of(hole)), "hole without outer ring"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(List.of(later, left)), "misordered"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(List.of(left, left)), "duplicate"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(List.of(topLeft, bottomRight)), "4 connected diagonal"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(List.of(offGrid)), "no raster up to 64"),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(null)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Contour(Arrays.asList(left, null))),
                () -> assertEquals(List.of(left, hole), new Contour(List.of(left, hole)).rings(), "a valid hand built contour"));
    }

    @Test
    void ringsAndTheirVerticesAreCopiedInAndOut() {
        double[] xy = {0, 0, 1, 0, 1, 1, 0, 1};
        Contour.Ring ring = new Contour.Ring(xy, false);
        xy[2] = 0.5;
        double[] out = ring.xy();
        out[0] = 0.25;
        List<Contour.Ring> rings = new ArrayList<>(List.of(ring));
        Contour contour = new Contour(rings);
        rings.clear();

        assertAll(
                () -> assertArrayEquals(new double[] {0, 0, 1, 0, 1, 1, 0, 1}, ring.xy()),
                () -> assertNotSame(ring.xy(), ring.xy()),
                () -> assertEquals(1, contour.rings().size()),
                () -> assertThrows(UnsupportedOperationException.class, () -> contour.rings().add(ring)),
                () -> assertEquals(ring, new Contour.Ring(new double[] {0, 0, 1, 0, 1, 1, 0, 1}, false)),
                () -> assertEquals(ring.hashCode(), new Contour.Ring(new double[] {0, 0, 1, 0, 1, 1, 0, 1}, false).hashCode()));
    }

    @Test
    void theViewsHoldOnlyPixelGeometryAndNeverProduceACanonicalGeometryColorOrLabel() {
        Set<Class<?>> instanceFieldTypes = Set.of(int.class, boolean.class, double[].class, List.class);
        for (Class<?> type : List.of(Contour.class, Contour.Ring.class, SignedDistanceField.class)) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    assertTrue(instanceFieldTypes.contains(field.getType()),
                            type.getSimpleName() + "." + field.getName() + " is " + field.getType());
                }
            }
            for (Method method : type.getMethods()) {
                Class<?> returned = method.getReturnType();
                boolean geometry = ShapePrimitive.class.isAssignableFrom(returned) || returned == VisualGeometry.class
                        || returned == Canonicalized.class;
                assertTrue(!geometry && (returned != String.class || method.getName().equals("toString")),
                        type.getSimpleName() + "." + method.getName() + " returns " + returned);
            }
        }
    }

    @Test
    void tracingIsDeterministic() {
        BinaryMask mask = random(new SplittableRandom(7), 64, 2);

        assertEquals(ok(Contour.of(mask)), ok(Contour.of(mask)));
    }

    /** A ring from integer corners of an {@code n x n} raster. */
    static Contour.Ring ring(boolean hole, int n, int... corners) {
        double[] xy = new double[corners.length];
        for (int i = 0; i < corners.length; i++) {
            xy[i] = (double) corners[i] / n;
        }
        return new Contour.Ring(xy, hole);
    }

    /** Pixels lit independently with probability {@code 1 / (density + 1)}. */
    static BinaryMask random(SplittableRandom random, int n, int density) {
        boolean[] lit = new boolean[n * n];
        for (int i = 0; i < lit.length; i++) {
            lit[i] = random.nextInt(density + 1) == 0;
        }
        long[] words = new long[(n * n + 63) >>> 6];
        for (int i = 0; i < lit.length; i++) {
            if (lit[i]) {
                words[i >>> 6] |= 1L << i;
            }
        }
        return ok(BinaryMask.of(n, n, words));
    }

    static BinaryMask upsample(BinaryMask mask, int factor) {
        int n = mask.width() * factor;
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (mask.get(x / factor, y / factor)) {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return ok(BinaryMask.of(n, n, words));
    }
}
