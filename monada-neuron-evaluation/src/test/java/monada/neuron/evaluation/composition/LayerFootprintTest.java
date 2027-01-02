// ABOUTME: Tests the layer footprint tool of issue #150: histogram parsing, the cases it builds and its output shape.
// ABOUTME: Checks orders of magnitude only, because retained bytes depend on the JVM's object layout.
package monada.neuron.evaluation.composition;

import monada.neuron.visual.Layer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayerFootprintTest {

    private final LayerFootprint footprint = new LayerFootprint();

    private int geometryObjects(List<Layer> layers) {
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        for (Layer layer : layers) {
            seen.put(layer.instance().geometry(), true);
        }
        return seen.size();
    }

    @Test
    void theTotalLineOfAHistogramGivesItsBytes() {
        String histogram = """
                 num     #instances         #bytes  class name (module)
                -------------------------------------------------------
                   1:         12345        6789000  [B (java.base@27)
                   2:          1000          32000  monada.neuron.visual.Layer
                Total         13345        6821000
                """;

        assertEquals(6_821_000, footprint.totalBytes(histogram));
        assertThrows(IllegalStateException.class, () -> footprint.totalBytes("no total here\n"));
    }

    @Test
    void aSharedCaseHoldsOneGeometryAndARebuiltCaseOnePerLayer() {
        assertEquals(1, geometryObjects(footprint.build(8, false)));
        assertEquals(8, geometryObjects(footprint.build(8, true)));
        assertEquals(footprint.build(8, false), footprint.build(8, true));
    }

    @Test
    void itPrintsOneRowPerCaseAndARebuiltGeometryRetainsMoreThanASharedOne() {
        var out = new ByteArrayOutputStream();

        int status = footprint.execute(new PrintStream(out, true, StandardCharsets.UTF_8), System.err);

        List<String> lines = out.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(0, status);
        assertEquals(8, lines.size(), lines.toString());
        assertEquals("layers\tgeometry\tcopies\tretained_bytes_per_copy\tretained_bytes_per_layer", lines.getFirst());
        long shared256 = Long.parseLong(lines.get(5).split("\t")[3]);
        long rebuilt256 = Long.parseLong(lines.get(6).split("\t")[3]);
        assertTrue(lines.get(5).startsWith("256\tshared\t100\t"), lines.get(5));
        assertTrue(lines.get(6).startsWith("256\trebuilt\t100\t"), lines.get(6));
        assertTrue(shared256 > 256 * 32, "256 layers retain more than 8 KiB, was " + shared256);
        assertTrue(rebuilt256 > 4 * shared256, "a geometry per layer costs far more: " + rebuilt256 + " against "
                + shared256);
        long layerBytes = Long.parseLong(lines.getLast().split("\t")[1]);
        assertTrue(layerBytes >= 24 && layerBytes <= 64, "one Layer object, was " + layerBytes);
    }
}
