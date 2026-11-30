package monada.neuron.visual;

import java.util.List;

/**
 * Host supplied segmentation for a composite fit (contract {@code visual-geometry/1} Section 4.9): the kinds of the
 * parts and of the holes the mask is made of. The fitter fits exactly these parts and holes; their order carries no
 * meaning. Holes are named because a hole that touches the outer edge (a notch) leaves no enclosed background to
 * infer it from. An annotation is never a label of what the mask depicts.
 *
 * <p>Both lists are copied and stored unmodifiable. The constructor throws {@link IllegalArgumentException} for a
 * null list or element and for empty {@code parts}. The caps of 16 parts and 16 holes are not checked here: the
 * fitter returns {@link VisualRejectionReason#CAP_EXCEEDED} for an annotation over them (Section 7).
 *
 * @param parts the kinds of the filled parts, at least one
 * @param holes the kinds of the holes, possibly empty
 */
public record Annotation(List<PrimitiveKind> parts, List<PrimitiveKind> holes) {

    public Annotation {
        parts = copied(parts, "parts");
        holes = copied(holes, "holes");
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("an annotation needs at least one part");
        }
    }

    private static List<PrimitiveKind> copied(List<PrimitiveKind> kinds, String name) {
        if (kinds == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        for (PrimitiveKind kind : kinds) {
            if (kind == null) {
                throw new IllegalArgumentException(name + " must not contain null");
            }
        }
        return List.copyOf(kinds);
    }
}
