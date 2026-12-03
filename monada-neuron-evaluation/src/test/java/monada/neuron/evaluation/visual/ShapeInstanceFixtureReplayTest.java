// ABOUTME: Replays every positive and composite mask fixture through ShapeInstance and InstanceRasterizer.
// ABOUTME: The instance render must equal the frozen fixture pixels bit for bit on every split (spec 0015, AC-10).
package monada.neuron.evaluation.visual;

import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Canonicalized;
import monada.neuron.visual.InstanceRasterizer;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.VisualGeometry;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The #146 half of gate V3 (contract Section 11.1): an instance built from a fixture's gold geometry and gold
 * transform renders exactly the fixture. The replay selects and scores nothing, so it runs on every split under the
 * lossless check wording of Section 8.10. Negative and ambiguous ids are left out, because the generator draws them
 * from predicates and not from a gold shape.
 *
 * <p>The geometry map is local to the test: Neuron keeps no registry, and reuse on exact equality is the caller's.
 */
class ShapeInstanceFixtureReplayTest {

    private final FixtureCatalogue catalogue = new FixtureCatalogue();
    private final GoldPrimitives primitives = new GoldPrimitives();
    private final InstanceRasterizer rasterizer = new InstanceRasterizer();

    private boolean drawnFromGold(FixtureDefinition definition) {
        return definition.group() == FixtureGroup.POSITIVE || definition.group() == FixtureGroup.COMPOSITE;
    }

    private VisualGeometry canonical(ShapePrimitive primitive) {
        Result<Canonicalized> result = VisualGeometry.canonicalize(primitive);
        if (!(result instanceof Result.Ok<Canonicalized>(Canonicalized canonicalized))) {
            return fail("gold shape is rejected: " + primitive);
        }
        assertEquals(new Transform2D(0, 0, 1, 0), canonicalized.pose(), "gold shape is not canonical: " + primitive);
        return canonicalized.geometry();
    }

    @Test
    void everyPositiveAndCompositeFixtureIsTheRenderOfAnInstanceOfItsGoldGeometry() {
        Map<String, FixtureDefinition> drawn = catalogue.definitions().stream().filter(this::drawnFromGold)
                .collect(Collectors.toMap(FixtureDefinition::id, Function.identity()));
        Map<ShapePrimitive, VisualGeometry> geometries = new HashMap<>();
        Map<String, VisualGeometry> geometryOfId = new HashMap<>();
        int replayed = 0;

        for (LoadedFixture fixture : VisualFixtureCorpus.open().loadEverySplitForLosslessChecks()) {
            FixtureDefinition definition = drawn.get(fixture.row().id());
            if (definition == null) {
                continue;
            }
            String name = fixture.row().id() + " at " + fixture.row().size();
            ShapePrimitive gold = primitives.primitive(definition.shape().orElseThrow());
            VisualGeometry geometry = geometries.computeIfAbsent(gold, this::canonical);
            GoldTransform g = definition.transform().orElseThrow();
            ShapeInstance instance = new ShapeInstance(geometry, new Transform2D(g.tx(), g.ty(), g.scale(),
                    g.rotation()), replayed);

            int n = fixture.row().size();
            BinaryMask mask = switch (rasterizer.render(instance, n)) {
                case Result.Ok<BinaryMask>(BinaryMask rendered) -> rendered;
                case Result.Rejected<BinaryMask> rejected -> fail(name + " did not render: " + rejected);
            };
            byte[] pixels = fixture.pixels();
            assertEquals(n, mask.width(), name);
            assertEquals(n, mask.height(), name);
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    assertEquals(pixels[y * n + x] != 0, mask.get(x, y), name + " at (" + x + ", " + y + ")");
                }
            }

            VisualGeometry earlier = geometryOfId.putIfAbsent(fixture.row().id(), geometry);
            if (earlier != null) {
                assertSame(earlier, geometry, name);
            }
            assertSame(geometry, instance.geometry(), name);
            replayed++;
        }

        assertEquals(48, drawn.size());
        assertEquals(96, replayed);
        // Circle, square, T1, T2, T3 and the 21 composites: one geometry object per distinct gold shape.
        assertEquals(26, geometries.size());
        assertEquals(drawn.keySet(), geometryOfId.keySet());
    }

    @Test
    void fixturesWithEqualGoldShapesShareOneGeometryReference() {
        Map<ShapePrimitive, VisualGeometry> geometries = new HashMap<>();
        Map<String, VisualGeometry> byId = new HashMap<>();
        for (FixtureDefinition definition : catalogue.definitions()) {
            if (drawnFromGold(definition)) {
                byId.put(definition.id(), geometries.computeIfAbsent(
                        primitives.primitive(definition.shape().orElseThrow()), this::canonical));
            }
        }

        // The circle at its base pose and at half that scale: equal gold shapes, one object.
        assertNotNull(byId.get("m-pos-01"));
        assertSame(byId.get("m-pos-01"), byId.get("m-pos-03"));
    }
}
