package monada.neuron.visual;

/**
 * The kind of one part or hole an {@link Annotation} names (contract {@code visual-geometry/1} Section 4.9, the
 * sketch's {@code Kind}). A kind is a geometry family, never a label: it says which primitive record a part is fitted
 * as, not what the silhouette depicts. A {@link #TRIANGLE} part is fitted as one of the catalogue triangles under a
 * similarity pose.
 */
public enum PrimitiveKind {
    CIRCLE,
    SQUARE,
    TRIANGLE
}
