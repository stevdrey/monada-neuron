// ABOUTME: Pins the eight poses the composition evaluation uses to the poses of the fixture catalogue (issue #150).
// ABOUTME: Lives in the fixture package because only it can read the catalogue's pose numbers.
package monada.neuron.evaluation.visual;

import monada.neuron.evaluation.composition.CompositionEvaluation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The evaluation writes the eight non circle poses of contract Section 8.4 as its own constants. This test reads the
 * pose number and the gold transform of every posed catalogue shape that is not a circle, and requires the constant
 * of that number to be the same four doubles. It reads the catalogue only: no split, no pixel, and it scores nothing.
 */
class CompositionPosePinTest {

    @Test
    void everyNonCirclePoseOfTheCatalogueIsTheConstantOfItsNumber() {
        boolean[] seen = new boolean[8];
        for (FixtureDefinition definition : new FixtureCatalogue().definitions()) {
            if (definition.pose().isEmpty() || definition.shape().orElseThrow() instanceof GoldShape.Circle) {
                continue;
            }
            int pose = definition.pose().getAsInt();
            assertEquals(definition.transform().orElseThrow(), CompositionEvaluation.POSES.get(pose - 1),
                    "pose " + pose);
            seen[pose - 1] = true;
        }

        assertEquals(8, CompositionEvaluation.POSES.size());
        for (int p = 1; p <= 8; p++) {
            assertTrue(seen[p - 1], "the catalogue uses pose " + p);
        }
    }
}
