// ABOUTME: One drawable layer of issue #150: a shape instance joined to an appearance, both by reference.
// ABOUTME: The unit the compositor draws; draw order comes from the instance ordinal, then list order.
package monada.neuron.visual;

/**
 * One placed shape with its paint (contract {@code visual-geometry/1} Sections 3.3 and 8.8). Many layers may share
 * one instance, one geometry or one appearance; a layer copies none of them.
 *
 * <p>A layer also keeps the cosine and the sine of its pose, evaluated once when it is built (ADR 0054), so drawing
 * it again costs no trigonometry. The pair is derived from the instance alone: it is package private and no part of
 * equality, which is the instance and then the appearance. It is a final class and not a record only because a
 * record cannot keep a derived value out of its components.
 */
public final class Layer {

    private final ShapeInstance instance;
    private final Appearance appearance;
    private final double poseCos;
    private final double poseSin;

    /**
     * @param instance the placed shape; never null
     * @param appearance its fill and alpha; never null
     * @throws IllegalArgumentException when either is null
     */
    public Layer(ShapeInstance instance, Appearance appearance) {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        if (appearance == null) {
            throw new IllegalArgumentException("appearance must not be null");
        }
        this.instance = instance;
        this.appearance = appearance;
        double rotation = instance.transform().rotation();
        // StrictMath returns exactly 1 and 0 for zero, and its sin and cos can each allocate a two element scratch
        // array (JDK 27, FdLibm), so skipping them keeps an unrotated layer free of that scratch by construction.
        if (rotation == 0) {
            this.poseCos = 1;
            this.poseSin = 0;
        } else {
            this.poseCos = StrictMath.cos(rotation);
            this.poseSin = StrictMath.sin(rotation);
        }
    }

    public ShapeInstance instance() {
        return instance;
    }

    public Appearance appearance() {
        return appearance;
    }

    /** {@code StrictMath.cos} of the pose rotation, the {@code cos} of Section 4.4. */
    double poseCos() {
        return poseCos;
    }

    /** {@code StrictMath.sin} of the pose rotation, the {@code sin} of Section 4.4. */
    double poseSin() {
        return poseSin;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Layer that && instance.equals(that.instance) && appearance.equals(that.appearance);
    }

    @Override
    public int hashCode() {
        return 31 * instance.hashCode() + appearance.hashCode();
    }

    @Override
    public String toString() {
        return "Layer[instance=" + instance + ", appearance=" + appearance + "]";
    }
}
