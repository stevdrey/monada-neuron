// ABOUTME: Replays every shape render fixture through the compositor from its gold layers (issue #150, AC-12).
// ABOUTME: A lossless check on gold layers only: no fitter runs, nothing is selected, so it may read every split.
package monada.neuron.evaluation.composition;

import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract {@code visual-geometry/1} Section 9.2, row "Composition versus direct mask fill (gold layers)": coverage
 * IoU {@code 1.0}, flat fills byte identical, textured and alpha blended fills within 1 byte per channel, for every
 * shape render id. The stored fixture pixels are the direct mask fill of the corpus' own renderer, pinned by hash.
 */
class CompositorFixtureReplayTest {

    private static List<CompositionEvaluation.Replay> replays;

    @BeforeAll
    static void replayEveryShapeRender() {
        VisualFixtureCorpus corpus = VisualFixtureCorpus.open();
        replays = new CompositionEvaluation(corpus).replay(corpus.loadEverySplitForLosslessChecks());
    }

    @Test
    void everyShapeRenderIdIsReplayedAtBothSizes() {
        Map<String, Integer> sizes = new TreeMap<>();
        for (CompositionEvaluation.Replay replay : replays) {
            sizes.merge(replay.id(), replay.size(), Integer::sum);
        }

        assertEquals(16, replays.size());
        assertEquals(8, sizes.size());
        sizes.forEach((id, sum) -> assertEquals(32 + 64, sum, id));
    }

    @Test
    void everyLayerRenderEqualsItsGoldCoverage() {
        for (CompositionEvaluation.Replay replay : replays) {
            assertTrue(replay.coverageExact(), replay.id() + "@" + replay.size());
        }
    }

    @Test
    void flatIdsAreByteIdenticalAndTheOthersAreWithinOneByte() {
        int flat = 0;
        for (CompositionEvaluation.Replay replay : replays) {
            String label = replay.id() + "@" + replay.size() + " (" + replay.fills() + ")";
            if (replay.fills().equals("flat")) {
                flat++;
                assertEquals(0, replay.tolerance(), label);
                assertEquals(0, replay.maxByteError(), label);
            } else {
                assertEquals(1, replay.tolerance(), label);
                assertTrue(replay.maxByteError() <= 1, label + " max error " + replay.maxByteError());
            }
            assertTrue(replay.pass(), label);
        }
        assertEquals(10, flat, "five flat ids at two sizes");
    }

    @Test
    void theRepresentationBytesFollowTheFixedLayouts() {
        for (CompositionEvaluation.Replay replay : replays) {
            if (replay.id().equals("c-shp-01")) {
                // Three fitted flat layers of 48 bytes; one shared circle (13) and one triangle (25).
                assertEquals(3 * 48 + 13 + 25, replay.sharedBytes());
                assertEquals(3 * 48 + 13 + 13 + 25, replay.copyBytes());
            }
            if (replay.id().equals("c-shp-06")) {
                // A stored background (12) and one fitted circle layer.
                assertEquals(12 + 48 + 13, replay.sharedBytes());
            }
            assertTrue(replay.copyBytes() >= replay.sharedBytes(), replay.id());
        }
    }

    @Test
    void theSupersampledErrorIsSmallOverallAndLargerOnEdgePixels() {
        for (CompositionEvaluation.Replay replay : replays) {
            String label = replay.id() + "@" + replay.size();
            // A square at scale 0.75 lands on whole pixels at both sizes, so it has no edge pixel; a circle always has.
            if (replay.id().equals("c-shp-02")) {
                assertTrue(replay.edgePixels() > 0, label + " has edge pixels");
            }
            for (int c = 0; c < 4; c++) {
                assertTrue(replay.errorAll()[c] >= 0 && replay.errorAll()[c] < 0.1,
                        label + " channel " + c + " error " + replay.errorAll()[c]);
                if (replay.edgePixels() == 0) {
                    // Not zero for a texture: the sub samples of one pixel can read different texels.
                    if (!replay.fills().equals("textured")) {
                        assertEquals(0.0, replay.errorAll()[c], label + " channel " + c);
                    }
                    assertTrue(Double.isNaN(replay.errorEdge()[c]), label + " channel " + c);
                } else {
                    assertTrue(replay.errorEdge()[c] >= replay.errorAll()[c], label + " channel " + c);
                }
            }
        }
    }
}
