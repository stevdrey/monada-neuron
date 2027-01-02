// ABOUTME: Tests the conversion of corpus gold layers into core layers for the composition evaluation (issue #150).
// ABOUTME: Covers exact values, shared geometry, ordinals, annotations, masks and the non canonical gold guard.
package monada.neuron.evaluation.composition;

import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.GoldLayer;
import monada.neuron.evaluation.visual.GoldShape;
import monada.neuron.evaluation.visual.GoldTransform;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Circle;
import monada.neuron.visual.Flat;
import monada.neuron.visual.Layer;
import monada.neuron.visual.PrimitiveKind;
import monada.neuron.visual.Square;
import monada.neuron.visual.Texture;
import monada.neuron.visual.Transform2D;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoldLayerConverterTest {

    private final VisualFixtureCorpus corpus = VisualFixtureCorpus.open();
    private final GoldLayerConverter converter = new GoldLayerConverter();
    private final GoldLayerConverter.Textures noTextures = (id, n) -> {
        throw new AssertionError("no texture expected, asked for " + id);
    };

    private LoadedFixture validation(String id, int size) {
        return corpus.load(FixtureSplit.VALIDATION).stream()
                .filter(fixture -> fixture.row().id().equals(id) && fixture.row().size() == size).findFirst()
                .orElseThrow();
    }

    @Test
    void aGoldShapeBecomesAPrimitiveWithEveryNumeratorDividedBy4096() {
        assertEquals(new Circle(0.5, 0.5, 0.5), converter.primitive(new GoldShape.Circle(2048, 2048, 2048)));
        assertEquals(new Square(0.25, 0.5, 0.5, 5000 / 4096.0),
                converter.primitive(new GoldShape.Square(1024, 2048, 2048, 5000)));
    }

    @Test
    void aCanonicalGoldShapeGivesItsGeometryAndAnyOtherShapeStopsTheConversion() {
        assertEquals(new Circle(0.5, 0.5, 0.5),
                converter.geometry(new GoldShape.Circle(2048, 2048, 2048)).primitive());

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> converter.geometry(new GoldShape.Circle(1024, 1024, 512)));
        assertTrue(thrown.getMessage().contains("not canonical"), thrown.getMessage());
    }

    @Test
    void aGoldPoseKeepsItsFourDoubles() {
        var pose = new GoldTransform(0x1.999999999999ap-3, -0x1.999999999999ap-4, 0x1.8p-1, 0x1.0c152382d7365p-1);

        assertEquals(new Transform2D(0x1.999999999999ap-3, -0x1.999999999999ap-4, 0x1.8p-1, 0x1.0c152382d7365p-1),
                converter.transform(pose));
    }

    @Test
    void theLayersOfTheDuckKeepTheirOrderShareTheCircleAndCarryTheirFlatColors() {
        List<GoldLayer> gold = corpus.goldLayers(validation("c-shp-01", 64));

        List<Layer> layers = converter.layers(gold, 64, noTextures);

        assertEquals(3, layers.size());
        for (int i = 0; i < layers.size(); i++) {
            assertEquals(i, layers.get(i).instance().ordinal());
            assertEquals(converter.transform(gold.get(i).transform()), layers.get(i).instance().transform());
        }
        assertSame(layers.get(0).instance().geometry(), layers.get(1).instance().geometry(),
                "two layers with the same gold circle share one geometry object");
        assertEquals(new Appearance(new Flat(0 / 255.0, 160 / 255.0, 0 / 255.0), 1), layers.get(0).appearance());
        assertEquals(new Appearance(new Flat(255 / 255.0, 200 / 255.0, 0 / 255.0), 1), layers.get(2).appearance());
    }

    @Test
    void aTextureFillIsTheDecodedImageOfTheNamedFixtureAtTheSameSize() {
        var layer = new GoldLayer(new GoldShape.Square(2048, 2048, 4096, 0), new GoldTransform(0, 0, 0.75, 0),
                Optional.empty(), new GoldLayer.Texture("some-texture"), 0.5, false);
        byte[] rgba = new byte[32 * 32 * 4];
        rgba[0] = (byte) 255;
        rgba[3] = (byte) 255;

        Appearance appearance = converter.appearance(layer, 32, (id, n) -> {
            assertEquals("some-texture", id);
            assertEquals(32, n);
            return rgba;
        });

        Texture texture = assertInstanceOf(Texture.class, appearance.fill());
        assertEquals(0.5, appearance.alpha());
        assertEquals(32, texture.image().width());
        assertEquals(1.0, texture.image().r().sample(0, 0));
        assertEquals(0.0, texture.image().alpha().sample(1, 0));
    }

    @Test
    void anAnnotationBecomesCoreKindsAndASinglePrimitiveHasNone() {
        var ring = new GoldLayer(new GoldShape.Circle(2048, 2048, 2048), new GoldTransform(0, 0, 0.75, 0),
                Optional.of(new GoldLayer.Annotation(List.of("CIRCLE"), List.of("SQUARE"))),
                new GoldLayer.Flat(1, 2, 3), 1, false);
        var plain = new GoldLayer(ring.geometry(), ring.transform(), Optional.empty(), ring.fill(), 1, false);

        assertEquals(Optional.of(new Annotation(List.of(PrimitiveKind.CIRCLE), List.of(PrimitiveKind.SQUARE))),
                converter.annotation(ring));
        assertEquals(Optional.empty(), converter.annotation(plain));
    }

    @Test
    void aCoverageRenderBecomesAMaskWithTheSamePixels() {
        byte[] coverage = new byte[32 * 32];
        coverage[0] = (byte) 255;
        coverage[5 * 32 + 7] = (byte) 255;

        BinaryMask mask = converter.mask(coverage, 32);

        assertEquals(2, mask.cardinality());
        assertTrue(mask.get(0, 0));
        assertTrue(mask.get(7, 5));
        assertFalse(mask.get(5, 7));
        assertThrows(IllegalArgumentException.class, () -> converter.mask(new byte[10], 32));
    }
}
