package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import java.util.List;

import static monada.neuron.visual.MaskArt.art;
import static monada.neuron.visual.MaskArt.render;
import static monada.neuron.visual.VisualFixtures.IDENTITY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Spec 0012 AC-7: the center rule and render arithmetic of contract Sections 4.3 and 4.4. */
class CenterRuleRasterizerTest {

    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    @Test
    void lightsPixelsWhoseCentersAreInsideTheCircle() {
        var mask = rasterizer.render(new Circle(0.5, 0.5, 0.5), IDENTITY, 4);

        assertEquals(art(
                ".##.",
                "####",
                "####",
                ".##."), render(mask));
    }

    @Test
    void countsACenterExactlyOnTheBoundaryAsInside() {
        // Pixel centers 0.375 and 0.625 lie exactly on the edges of a square of side 0.25. The circle is centered
        // on the pixel center (0.375, 0.375) with radius 0.25, so its four axis neighbours lie exactly on it.
        var square = rasterizer.render(new Square(0.5, 0.5, 0.25, 0), IDENTITY, 4);
        var circle = rasterizer.render(new Circle(0.375, 0.375, 0.25), IDENTITY, 4);

        assertAll(
                () -> assertEquals(art(
                        "....",
                        ".##.",
                        ".##.",
                        "...."), render(square)),
                () -> assertEquals(art(
                        ".#..",
                        "###.",
                        ".#..",
                        "...."), render(circle)));
    }

    @Test
    void rendersATriangleWithItsClosedEdges() {
        var mask = rasterizer.render(new Triangle(0.5, 0, 1, 1, 0, 1), IDENTITY, 4);

        assertEquals(art(
                "....",
                ".##.",
                ".##.",
                "####"), render(mask));
    }

    @Test
    void countsCentersExactlyOnEveryTriangleEdgeAsInside() {
        // covers: AC-7. The top and left edges run through the first row and column of pixel centers, and the
        // sloping edge through the centers on the anti diagonal; every edge function is exactly zero there.
        var mask = rasterizer.render(new Triangle(0.125, 0.125, 0.875, 0.125, 0.125, 0.875), IDENTITY, 4);

        assertEquals(art(
                "####",
                "###.",
                "##..",
                "#..."), render(mask));
    }

    @Test
    void countsACenterExactlyOnAHoleBoundaryAsBackground() {
        // covers: AC-7, contract Section 4.3. The hole's edges run through the four inner pixel centers (0.375 and
        // 0.625), and a hole is closed too, so all four are carved out.
        var frame = new Composite(List.of(new Square(0.5, 0.5, 1, 0)), List.of(new Square(0.5, 0.5, 0.25, 0)));

        assertEquals(art(
                "####",
                "#..#",
                "#..#",
                "####"), render(rasterizer.render(frame, IDENTITY, 4)));
    }

    @Test
    void rendersARotatedSquareAboutItsOwnCenter() {
        // A quarter turn is outside the stored period, so a diamond is tested through the pose instead.
        var diamond = rasterizer.render(new Square(0.5, 0.5, 1, 0), new Transform2D(0, 0, 0.5, Math.PI / 4), 8);

        assertEquals(art(
                "........",
                "........",
                "...##...",
                "..####..",
                "..####..",
                "...##...",
                "........",
                "........"), render(diamond));
    }

    @Test
    void aCompositeIsInsideAnyPartAndNotInsideAnyHole() {
        var ring = new Composite(List.of(new Circle(0.5, 0.5, 0.5)), List.of(new Circle(0.5, 0.5, 0.25)));
        var twoParts = new Composite(
                List.of(new Square(0.25, 0.25, 0.5, 0), new Square(0.75, 0.75, 0.5, 0)),
                List.of(new Circle(0.875, 0.875, 0.125), new Square(0, 0, 0.5, 0)));

        assertAll(
                () -> assertEquals(art(
                        ".##.",
                        "#..#",
                        "#..#",
                        ".##."), render(rasterizer.render(ring, IDENTITY, 4))),
                () -> assertEquals(art(
                        ".#..",
                        "##..",
                        "..##",
                        "..#."), render(rasterizer.render(twoParts, IDENTITY, 4))));
    }

    @Test
    void appliesThePoseThroughItsInverse() {
        var square = new Square(0.5, 0.5, 1, 0);

        assertAll(
                () -> assertEquals(art(
                        "....",
                        ".##.",
                        ".##.",
                        "...."), render(rasterizer.render(square, new Transform2D(0, 0, 0.5, 0), 4))),
                () -> assertEquals(art(
                        "....",
                        "....",
                        "..##",
                        "..##"), render(rasterizer.render(square, new Transform2D(0.25, 0.25, 0.5, 0), 4))));
    }

    @Test
    void treatsCanonicalPointsOutsideTheUnitSquareAsBackground() {
        // The circle reaches past the unit square; only the part inside the canonical frame can be lit.
        var oversized = new Circle(0.5, 0.5, 4);

        assertAll(
                () -> assertEquals(16, rasterizer.render(oversized, IDENTITY, 4).cardinality()),
                () -> assertEquals(art(
                        "....",
                        ".##.",
                        ".##.",
                        "...."), render(rasterizer.render(oversized, new Transform2D(0, 0, 0.5, 0), 4))),
                () -> assertEquals(art(
                        "..##",
                        "..##",
                        "..##",
                        "..##"), render(rasterizer.render(oversized, new Transform2D(0.5, 0, 1, 0), 4))));
    }

    @Test
    void rendersEverySupportedSizeAndThrowsOutsideIt() {
        var circle = new Circle(0.5, 0.5, 0.5);

        assertAll(
                () -> assertEquals(1, rasterizer.render(circle, IDENTITY, 1).cardinality()),
                () -> assertEquals(64, rasterizer.render(circle, IDENTITY, 64).width()),
                () -> assertThrows(IllegalArgumentException.class, () -> rasterizer.render(circle, IDENTITY, 0)),
                () -> assertThrows(IllegalArgumentException.class, () -> rasterizer.render(circle, IDENTITY, 65)));
    }

    @Test
    void twoRendersAreBitIdentical() {
        var first = rasterizer.render(VisualFixtures.DUCK, new Transform2D(0.1, -0.05, 0.75, 0.3), 64);
        var second = new CenterRuleRasterizer().render(VisualFixtures.DUCK, new Transform2D(0.1, -0.05, 0.75, 0.3), 64);

        assertArrayEquals(first.words(), second.words());
    }

    // Spec 0017 (issue #150): the compiled entry point, the canonical point and the re aimed placement.

    @Test
    void aCompiledShapeRendersTheSameMaskAsItsPrimitive() {
        var pose = new Transform2D(0.1, -0.05, 0.6, 0.7);
        for (ShapePrimitive shape : List.of(VisualFixtures.CIRCLE, VisualFixtures.T3, VisualFixtures.DUCK,
                VisualFixtures.RING)) {
            assertEquals(rasterizer.render(shape, pose, 64), rasterizer.render(rasterizer.compile(shape), pose, 64));
        }
        assertThrows(IllegalArgumentException.class,
                () -> rasterizer.render(rasterizer.compile(VisualFixtures.CIRCLE), IDENTITY, 65));
    }

    @Test
    void theCanonicalPointOfAPixelIsTheInversePoseOfItsCenter() {
        var pose = new Transform2D(0.2, -0.1, 0.375, 0.5);
        var placement = rasterizer.place(rasterizer.compile(VisualFixtures.SQUARE), pose.tx(), pose.ty(),
                pose.scale(), pose.rotation());

        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                double[] expected = pose.applyInverse((x + 0.5) / 32, (y + 0.5) / 32);
                double u = placement.u(x, y, 32);
                double v = placement.v(x, y, 32);

                assertEquals(expected[0], u);
                assertEquals(expected[1], v);
                assertEquals(u >= 0 && u <= 1 && v >= 0 && v <= 1, placement.covers(x, y, 32));
            }
        }
    }

    @Test
    void aReAimedPlacementDecidesEveryPixelAsAFreshOne() {
        var circle = rasterizer.compile(VisualFixtures.CIRCLE);
        var duck = rasterizer.compile(VisualFixtures.DUCK);
        var reused = rasterizer.place(circle, 0, 0, 1, 0);

        for (Transform2D pose : VisualFixtures.GOLD_POSES) {
            for (var shape : List.of(duck, circle)) {
                var fresh = rasterizer.place(shape, pose.tx(), pose.ty(), pose.scale(), pose.rotation());
                reused.aim(shape, pose.tx(), pose.ty(), pose.scale(), StrictMath.cos(pose.rotation()),
                        StrictMath.sin(pose.rotation()));

                assertEquals(fresh.scale(), reused.scale());
                assertEquals(fresh.centerX(), reused.centerX());
                assertEquals(fresh.centerY(), reused.centerY());
                assertArrayEquals(fresh.window(64), reused.window(64));
                for (int y = 0; y < 64; y++) {
                    for (int x = 0; x < 64; x++) {
                        assertEquals(fresh.covers(x, y, 64), reused.covers(x, y, 64));
                        assertEquals(fresh.u(x, y, 64), reused.u(x, y, 64));
                        assertEquals(fresh.v(x, y, 64), reused.v(x, y, 64));
                    }
                }
            }
        }
    }

    @Test
    void anAimWithThePairOneAndZeroMatchesAPlacementAtRotationZero() {
        // The pair an unrotated Layer keeps without calling StrictMath.
        assertEquals(1.0, StrictMath.cos(0.0));
        assertEquals(0L, Double.doubleToRawLongBits(StrictMath.sin(0.0)));
        var shape = rasterizer.compile(VisualFixtures.T3);
        var aimed = rasterizer.unaimed();
        for (double zero : new double[] {0.0, -0.0}) {
            var fresh = rasterizer.place(shape, 0.2, -0.1, 0.375, zero);
            aimed.aim(shape, 0.2, -0.1, 0.375, 1, 0);
            for (int n : new int[] {1, 31, 64}) {
                for (int y = 0; y < n; y++) {
                    for (int x = 0; x < n; x++) {
                        assertEquals(Double.doubleToRawLongBits(fresh.u(x, y, n)),
                                Double.doubleToRawLongBits(aimed.u(x, y, n)));
                        assertEquals(Double.doubleToRawLongBits(fresh.v(x, y, n)),
                                Double.doubleToRawLongBits(aimed.v(x, y, n)));
                        assertEquals(fresh.covers(x, y, n), aimed.covers(x, y, n));
                    }
                }
            }
        }
    }

    @Test
    void anUnaimedPlacementCoversNothing() {
        var placement = rasterizer.unaimed();

        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                assertEquals(false, placement.covers(x, y, 8));
            }
        }
    }
}
