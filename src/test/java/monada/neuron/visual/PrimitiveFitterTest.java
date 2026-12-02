package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.SQUARE;
import static monada.neuron.visual.VisualFixtures.T1;
import static monada.neuron.visual.VisualFixtures.T2;
import static monada.neuron.visual.VisualFixtures.T3;
import static monada.neuron.visual.VisualFixtures.circle;
import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.square;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The primitive fitter of issue #144 on tiny inline masks and on masks rendered by the package's own rasterizer at
 * poses that are not fixture poses (contract Section 8.1: core tests never read the fixture files).
 */
class PrimitiveFitterTest {

    private final PrimitiveFitter fitter = new PrimitiveFitter(FitThresholds.SELECTED);
    private final PrimitiveFitter permissive = new PrimitiveFitter(FitThresholds.PERMISSIVE);
    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    @Test
    void precedenceAbstainsBeforeAnyFitting() {
        assertEquals(AbstainReason.EMPTY, abstain(fitter.fit(MaskArt.parse("....", "....", "....", "...."))));
        assertEquals(AbstainReason.TOO_SMALL, abstain(fitter.fit(MaskArt.parse("....", "####", "....", "...."))));
        assertEquals(AbstainReason.TOO_SMALL, abstain(fitter.fit(MaskArt.parse(".#..", ".#..", ".#..", ".#.."))));
        assertEquals(AbstainReason.TOO_SMALL, abstain(fitter.fit(MaskArt.parse("....", "..#.", "....", "...."))));
        assertEquals(AbstainReason.FULL, abstain(fitter.fit(MaskArt.parse("####", "####", "####", "####"))));
        // 1023 of 1024 pixels is a fraction of 0.99902, at or above the 0.999 bar.
        long[] words = new long[16];
        Arrays.fill(words, -1L);
        words[8] &= ~(1L << 16);
        assertEquals(AbstainReason.FULL, abstain(fitter.fit(ok(BinaryMask.of(32, 32, words)))));
    }

    @Test
    void tooSmallComesBeforeFullAndTheFitThresholdIsInclusive() {
        // A 1x1 lit mask is both full and below two pixels; Section 4.9 puts TOO_SMALL first.
        assertEquals(AbstainReason.TOO_SMALL, abstain(fitter.fit(MaskArt.parse("#"))));
        VisualGeometry circle = ok(VisualGeometry.canonicalize(CIRCLE)).geometry();
        VisualGeometry square = ok(VisualGeometry.canonicalize(SQUARE)).geometry();
        FitResult.Hypotheses atBar = new FitResult.Hypotheses(List.of(
                new ShapeHypothesis(circle, new Transform2D(0, 0, 0.5, 0), 0.80, 0),
                new ShapeHypothesis(square, new Transform2D(0, 0, 0.5, 0), 0.70, 1)));
        PrimitiveFitter selected = new PrimitiveFitter(new FitThresholds(0.80, 0.02));

        // A score equal to τ_fit stays ("drop every candidate below τ_fit"); the one below it is dropped.
        FitResult.Hypotheses kept = assertInstanceOf(FitResult.Hypotheses.class, selected.applyThresholds(atBar));
        assertEquals(1, kept.ranked().size());
        assertEquals(0.80, kept.top().score());
        assertEquals(AbstainReason.NO_PRIMITIVE_ABOVE_MARGIN,
                assertInstanceOf(FitResult.Abstain.class, new PrimitiveFitter(new FitThresholds(0.81, 0.02))
                        .applyThresholds(atBar)).reason());
    }

    @Test
    void fittedPartsOrHolesThatSnapToOneShapeAbstainInsteadOfLosingAnEntry() {
        // Section 4.2 keeps equal snapped shapes once; Section 4.9 asks for exactly the annotated parts and holes.
        // Two fitted parts (or holes) on one grid shape must therefore give no hypothesis, not a smaller composite.
        Square left = square(1400, 2048, 1600);
        Square right = square(2700, 2048, 1600);
        Square hole = square(1400, 2048, 400);
        BinaryMask mask = rasterizer.render(new Composite(List.of(left, right), List.of(hole)),
                VisualFixtures.IDENTITY, 32);
        MaskStatistics stats = MaskStatistics.of(mask);
        CompositeFitter composites = new CompositeFitter();

        ShapeHypothesis exact = composites.composed(mask, stats, List.of(left, right), List.of(hole));
        assertEquals(2, ((Composite) exact.geometry().primitive()).parts().size());
        assertEquals(1, ((Composite) exact.geometry().primitive()).holes().size());
        assertEquals(1.0, exact.score());
        assertEquals(null, composites.composed(mask, stats, List.of(left, left), List.of(hole)));
        assertEquals(null, composites.composed(mask, stats, List.of(left, right), List.of(hole, hole)));
    }

    @Test
    void aShapeOfExactlyTwoPixelsIsFittedNotDroppedByTheTwoPixelFloor() {
        // A pose of scale 0.5 renders this 2x2 square exactly; the search must not settle a hair below the floor.
        BinaryMask mask = MaskArt.parse("....", ".##.", ".##.", "....");
        FitResult annotated = ok(fitter.fit(mask, annotation(PrimitiveKind.SQUARE)));
        FitResult.Hypotheses composite = assertInstanceOf(FitResult.Hypotheses.class, annotated, annotated::toString);
        assertEquals(1.0, composite.top().score());
        assertTrue(composite.top().pose().scale() * 4 >= 2);
        FitResult plain = ok(permissive.fit(mask));
        FitResult.Hypotheses hypotheses = assertInstanceOf(FitResult.Hypotheses.class, plain, plain::toString);
        assertEquals(1.0, hypotheses.top().score());
    }

    @Test
    void theOutsidePenaltyCountsOnlyPixelCentersBeyondTheFrame() {
        PoseFitter poses = new PoseFitter();
        FitCandidate circle = FitCandidate.CATALOGUE.getFirst();
        PoseFitter.PlacementScore gain = poses.gain(new double[32 * 32], 32, 16, 0.5, 0.5, 0);

        // Fully inside: whatever its pixel count, it pays nothing.
        for (double scale : new double[] {0.31, 0.33, 0.37, 0.41}) {
            assertEquals(0.0, gain.score(poses.place(circle, new double[] {0.013, -0.027, scale, 0})));
        }
        // Half past the right edge: about half its pixel centers lie beyond the frame.
        assertTrue(gain.score(poses.place(circle, new double[] {0.5, 0, 0.4, 0})) < -16 * 50);
    }

    @Test
    void aReportedPoseKeepsTheCandidateWhenThePeriodReductionWouldLeaveTheTranslationRange() {
        PoseFitter poses = new PoseFitter();
        FitCandidate t1 = FitCandidate.CATALOGUE.get(2);
        double rotation = -2.0;
        double[] point = {1.9, 1.9, 3.5, rotation};
        // Precondition: the reduced rotation's corrected translation leaves [-1, 2].
        double reduced = rotation + 2 * Math.PI / 3;
        double shiftX = 3.5 * ((t1.centroidX() * StrictMath.cos(rotation) - t1.centroidY() * StrictMath.sin(rotation))
                - (t1.centroidX() * StrictMath.cos(reduced) - t1.centroidY() * StrictMath.sin(reduced)));
        double shiftY = 3.5 * ((t1.centroidX() * StrictMath.sin(rotation) + t1.centroidY() * StrictMath.cos(rotation))
                - (t1.centroidX() * StrictMath.sin(reduced) + t1.centroidY() * StrictMath.cos(reduced)));
        assertTrue(1.9 + shiftX > 2 || 1.9 + shiftY > 2 || 1.9 + shiftX < -1 || 1.9 + shiftY < -1);

        Transform2D pose = poses.reported(point, t1);
        assertEquals(new Transform2D(1.9, 1.9, 3.5, rotation), pose);
        // Inside the range, the rotation is reduced to the period.
        Transform2D reducedPose = poses.reported(new double[] {0, 0, 0.7, rotation}, t1);
        assertTrue(reducedPose.rotation() >= 0 && reducedPose.rotation() < 2 * Math.PI / 3);
    }

    @Test
    void aMaskThatIsNotSquareIsRejectedAndAnAnnotationOverTheCapsBeforeIt() {
        BinaryMask wide = MaskArt.parse("######", "######");
        Annotation seventeen = new Annotation(Collections.nCopies(17, PrimitiveKind.CIRCLE), List.of());
        Annotation seventeenHoles = new Annotation(List.of(PrimitiveKind.SQUARE),
                Collections.nCopies(17, PrimitiveKind.CIRCLE));

        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(fitter.fit(wide)));
        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                rejection(fitter.fit(wide, annotation(PrimitiveKind.SQUARE))));
        assertEquals(VisualRejectionReason.CAP_EXCEEDED, rejection(fitter.fit(wide, seventeen)));
        assertEquals(VisualRejectionReason.CAP_EXCEEDED, rejection(fitter.fit(filledSquare(16), seventeenHoles)));
    }

    @Test
    void anAnnotationWithoutHolesAbstainsWhenTheMaskHasMoreComponentsThanParts() {
        BinaryMask twoBlobs = MaskArt.parse(
                "##....",
                "##....",
                "......",
                "......",
                "....##",
                "....##");
        // Two 4x4 blocks that touch only at one corner.
        BinaryMask diagonalTouch = MaskArt.parse(
                "................",
                "................",
                "................",
                "................",
                "....####........",
                "....####........",
                "....####........",
                "....####........",
                "........####....",
                "........####....",
                "........####....",
                "........####....",
                "................",
                "................",
                "................",
                "................");

        assertEquals(AbstainReason.PART_COUNT_MISMATCH,
                abstain(fitter.fit(twoBlobs, annotation(PrimitiveKind.SQUARE))));
        // Foreground is 8 connected, so two squares touching at a corner are one component.
        assertInstanceOf(FitResult.Hypotheses.class,
                ok(permissive.fit(diagonalTouch, annotation(PrimitiveKind.SQUARE))));
        // An annotation that names a hole never takes the reason: one hole can split one part.
        assertTrue(!(ok(permissive.fit(twoBlobs, new Annotation(List.of(PrimitiveKind.SQUARE),
                List.of(PrimitiveKind.SQUARE)))) instanceof FitResult.Abstain(AbstainReason reason))
                || reason != AbstainReason.PART_COUNT_MISMATCH);
    }

    @Test
    void eachCataloguePrimitiveAtAnOffFixturePoseFitsItsOwnCanonicalGeometry() {
        assertFitsAs(CIRCLE, new Transform2D(0.07, -0.11, 0.62, 0), 0, 32);
        assertFitsAs(CIRCLE, new Transform2D(0.07, -0.11, 0.62, 0), 0, 64);
        assertFitsAs(SQUARE, new Transform2D(-0.05, 0.08, 0.55, Math.toRadians(20)), 1, 64);
        assertFitsAs(T1, new Transform2D(0.02, 0.03, 0.7, Math.toRadians(70)), 2, 64);
        assertFitsAs(T2, new Transform2D(-0.04, 0.05, 0.66, Math.toRadians(-50)), 3, 64);
        assertFitsAs(T3, new Transform2D(0.05, 0.02, 0.68, Math.toRadians(100)), 4, 64);
    }

    @Test
    void aShapeClippedByTheFrameIsFittedWithTheSameClipping() {
        assertFitsAs(SQUARE, new Transform2D(0.33, 0.05, 0.6, Math.toRadians(10)), 1, 64);
        assertFitsAs(CIRCLE, new Transform2D(-0.25, 0.2, 0.7, 0), 0, 32);
    }

    @Test
    void reportedRotationsLieInTheSymmetryPeriod() {
        for (int degrees = -170; degrees <= 170; degrees += 85) {
            BinaryMask square = rasterizer.render(SQUARE, new Transform2D(0, 0, 0.6, Math.toRadians(degrees)), 32);
            BinaryMask t1 = rasterizer.render(T1, new Transform2D(0, 0, 0.7, Math.toRadians(degrees)), 32);
            for (ShapeHypothesis h : ((FitResult.Hypotheses) ok(permissive.fit(square))).ranked()) {
                assertPeriod(h);
            }
            for (ShapeHypothesis h : ((FitResult.Hypotheses) ok(permissive.fit(t1))).ranked()) {
                assertPeriod(h);
            }
        }
    }

    @Test
    void negativesAbstainWithoutFabricatingAShape() {
        StringBuilder[] board = new StringBuilder[16];
        StringBuilder[] diagonal = new StringBuilder[16];
        for (int y = 0; y < 16; y++) {
            board[y] = new StringBuilder();
            diagonal[y] = new StringBuilder();
            for (int x = 0; x < 16; x++) {
                board[y].append((x + y) % 2 == 0 ? '#' : '.');
                diagonal[y].append(x == y ? '#' : '.');
            }
        }
        assertEquals(AbstainReason.NO_PRIMITIVE_ABOVE_MARGIN, abstain(fitter.fit(MaskArt.parse(rows(board)))));
        assertEquals(AbstainReason.NO_PRIMITIVE_ABOVE_MARGIN, abstain(fitter.fit(MaskArt.parse(rows(diagonal)))));
    }

    @Test
    void twoCandidatesThatExplainTheMaskEquallyAreAmbiguous() {
        // A 4x4 block is both the square of side 4 px and the closed disc of radius 2.25 px by the center rule.
        BinaryMask block = MaskArt.parse(
                "............", "............", "............", "............",
                "....####....", "....####....", "....####....", "....####....",
                "............", "............", "............", "............");
        FitResult.Hypotheses all = (FitResult.Hypotheses) ok(permissive.fit(block));

        assertEquals(1.0, all.ranked().get(0).score());
        assertEquals(1.0, all.ranked().get(1).score());
        assertEquals(AbstainReason.AMBIGUOUS, abstain(fitter.fit(block)));
    }

    @Test
    void applyingThresholdsToAPermissiveFitEqualsFittingWithThem() {
        List<BinaryMask> masks = List.of(
                rasterizer.render(CIRCLE, new Transform2D(0.1, 0, 0.5, 0), 32),
                rasterizer.render(T2, new Transform2D(0, 0.1, 0.6, 1), 32),
                MaskArt.parse("##..", "##..", "....", "...."));
        for (BinaryMask mask : masks) {
            assertEquals(ok(fitter.fit(mask)), fitter.applyThresholds(ok(permissive.fit(mask))));
        }
        assertThrows(IllegalArgumentException.class, () -> fitter.applyThresholds(null));
        assertThrows(IllegalArgumentException.class, () -> fitter.fit(null));
        assertThrows(IllegalArgumentException.class, () -> fitter.fit(filledSquare(8), null));
        assertThrows(IllegalArgumentException.class, () -> new PrimitiveFitter(null));
    }

    @Test
    void fittingIsDeterministicAndScoresAreTheRenderedIou() {
        BinaryMask mask = rasterizer.render(T3, new Transform2D(-0.03, 0.04, 0.6, 2.5), 32);
        FitResult first = ok(new PrimitiveFitter(FitThresholds.PERMISSIVE).fit(mask));
        FitResult second = ok(new PrimitiveFitter(FitThresholds.PERMISSIVE).fit(mask));

        assertEquals(first, second);
        for (ShapeHypothesis h : ((FitResult.Hypotheses) first).ranked()) {
            assertEquals(ok(h.render(32)).iou(mask), h.score());
        }
    }

    @Test
    void anAnnotatedFitReturnsOneCompositeOfExactlyTheAnnotatedKinds() {
        Composite apart = new Composite(List.of(circle(900, 2048, 900), square(3196, 2048, 1800)), List.of());
        BinaryMask mask = rasterizer.render(apart, new Transform2D(0.02, -0.03, 0.8, 0), 64);

        FitResult forward = ok(fitter.fit(mask, new Annotation(List.of(PrimitiveKind.CIRCLE, PrimitiveKind.SQUARE),
                List.of())));
        FitResult reversed = ok(fitter.fit(mask, new Annotation(List.of(PrimitiveKind.SQUARE, PrimitiveKind.CIRCLE),
                List.of())));

        FitResult.Hypotheses hypotheses = assertInstanceOf(FitResult.Hypotheses.class, forward);
        assertEquals(1, hypotheses.ranked().size());
        ShapeHypothesis top = hypotheses.top();
        assertEquals(ShapeHypothesis.COMPOSITE_ORDINAL, top.ordinal());
        Composite fitted = assertInstanceOf(Composite.class, top.geometry().primitive());
        assertEquals(2, fitted.parts().size());
        assertTrue(fitted.parts().stream().anyMatch(Circle.class::isInstance));
        assertTrue(fitted.parts().stream().anyMatch(Square.class::isInstance));
        assertTrue(top.score() >= 0.95, "score " + top.score());
        assertEquals(forward, reversed);
    }

    @Test
    void anAnnotatedHoleIsFittedWhetherItIsEnclosedOrTouchesTheEdge() {
        Composite ring = new Composite(List.of(CIRCLE), List.of(circle(2048, 2048, 1000)));
        Composite notch = new Composite(List.of(SQUARE), List.of(square(2048, 400, 800)));
        Annotation circleWithHole = new Annotation(List.of(PrimitiveKind.CIRCLE), List.of(PrimitiveKind.CIRCLE));
        Annotation squareWithHole = new Annotation(List.of(PrimitiveKind.SQUARE), List.of(PrimitiveKind.SQUARE));

        assertCompositeScore(ring, circleWithHole);
        assertCompositeScore(notch, squareWithHole);
    }

    @Test
    void maskStatisticsCountEightConnectedComponentsAndFillEnclosedBackground() {
        MaskStatistics ring = MaskStatistics.of(MaskArt.parse(
                "#####",
                "#...#",
                "#.#.#",
                "#...#",
                "#####"));
        MaskStatistics open = MaskStatistics.of(MaskArt.parse(
                "#####",
                "#...#",
                "#...#",
                "#...#",
                "##.##"));

        assertEquals(2, ring.componentCount());
        boolean[] filled = ring.filled();
        for (boolean pixel : filled) {
            assertTrue(pixel);
        }
        assertEquals(15, open.count);
        int filledOpen = 0;
        for (boolean pixel : open.filled()) {
            filledOpen += pixel ? 1 : 0;
        }
        assertEquals(15, filledOpen, "background that reaches the border is not a hole");
    }

    private void assertFitsAs(ShapePrimitive shape, Transform2D pose, int ordinal, int n) {
        BinaryMask mask = rasterizer.render(shape, pose, n);
        FitResult.Hypotheses hypotheses = assertInstanceOf(FitResult.Hypotheses.class, ok(fitter.fit(mask)),
                shape + " at " + pose);
        ShapeHypothesis top = hypotheses.top();
        assertEquals(ordinal, top.ordinal(), shape + " at " + pose);
        assertEquals(ok(VisualGeometry.canonicalize(shape)).geometry(), top.geometry());
        assertTrue(top.score() >= 0.98, shape + " at " + pose + " scored " + top.score());
        assertPeriod(top);
    }

    private void assertCompositeScore(Composite shape, Annotation annotation) {
        BinaryMask mask = rasterizer.render(shape, new Transform2D(0, 0, 0.7, 0), 64);
        FitResult.Hypotheses hypotheses = assertInstanceOf(FitResult.Hypotheses.class,
                ok(fitter.fit(mask, annotation)));
        Composite fitted = assertInstanceOf(Composite.class, hypotheses.top().geometry().primitive());
        assertEquals(annotation.holes().size(), fitted.holes().size());
        assertTrue(hypotheses.top().score() >= 0.95, shape + " scored " + hypotheses.top().score());
    }

    private void assertPeriod(ShapeHypothesis h) {
        double rotation = h.pose().rotation();
        switch (h.ordinal()) {
            case 0 -> assertEquals(0.0, rotation);
            case 1 -> assertTrue(rotation >= 0 && rotation < Math.PI / 2, "square rotation " + rotation);
            case 2 -> assertTrue(rotation >= 0 && rotation < 2 * Math.PI / 3, "T1 rotation " + rotation);
            default -> assertTrue(rotation > -Math.PI && rotation <= Math.PI, "rotation " + rotation);
        }
    }

    private BinaryMask filledSquare(int n) {
        long[] words = new long[(n * n + 63) >>> 6];
        Arrays.fill(words, 0);
        for (int y = 2; y < n - 2; y++) {
            for (int x = 2; x < n - 2; x++) {
                int bit = y * n + x;
                words[bit >>> 6] |= 1L << bit;
            }
        }
        return ok(BinaryMask.of(n, n, words));
    }

    private Annotation annotation(PrimitiveKind part) {
        return new Annotation(List.of(part), List.of());
    }

    private String[] rows(StringBuilder[] rows) {
        String[] text = new String[rows.length];
        for (int i = 0; i < rows.length; i++) {
            text[i] = rows[i].toString();
        }
        return text;
    }

    private AbstainReason abstain(Result<FitResult> result) {
        return assertInstanceOf(FitResult.Abstain.class, ok(result)).reason();
    }

    private VisualRejectionReason rejection(Result<FitResult> result) {
        return switch (result) {
            case Result.Rejected<FitResult>(VisualRejection rejection) -> rejection.reason();
            case Result.Ok<FitResult> ok -> throw new AssertionError("expected a rejection, got " + ok);
        };
    }
}
