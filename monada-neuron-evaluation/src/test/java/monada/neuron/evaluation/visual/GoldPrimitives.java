// ABOUTME: Test only conversion of a corpus gold shape (grid numerators) into a monada.neuron.visual primitive.
// ABOUTME: Shared by the tests that compare the corpus with the core visual package; never part of main sources.
package monada.neuron.evaluation.visual;

import monada.neuron.visual.Circle;
import monada.neuron.visual.Composite;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.Triangle;

/**
 * Lives in the test source set because the corpus itself may not refer to the types it is the gold reference for
 * ({@code EvaluationVisualBoundaryTest}).
 */
final class GoldPrimitives {

    private static final double GRID = 4096.0;

    /** The gold shape with every numerator divided by {@code 4096.0}. */
    ShapePrimitive primitive(GoldShape shape) {
        return switch (shape) {
            case GoldShape.Circle c -> new Circle(c.cx() / GRID, c.cy() / GRID, c.r() / GRID);
            case GoldShape.Square s -> new Square(s.cx() / GRID, s.cy() / GRID, s.side() / GRID,
                    s.rotation() / GRID);
            case GoldShape.Triangle t -> new Triangle(t.x1() / GRID, t.y1() / GRID, t.x2() / GRID, t.y2() / GRID,
                    t.x3() / GRID, t.y3() / GRID);
            case GoldShape.Composite c -> new Composite(c.parts().stream().map(this::primitive).toList(),
                    c.holes().stream().map(this::primitive).toList());
        };
    }
}
