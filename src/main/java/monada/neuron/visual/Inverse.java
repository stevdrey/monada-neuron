package monada.neuron.visual;

/**
 * The reconstruction of one plane from a spatial spectrum, with the two diagnostics the clamp would otherwise hide
 * (contract {@code visual-geometry/1} Sections 3.4 and 6.1, issue #148).
 *
 * <p>The inverse computes real values, records how far the largest one fell outside {@code [0, 1]} and how large the
 * largest imaginary residue was, then drops the residue and clamps into {@code [0, 1]}, because an
 * {@link ImagePlane} holds no other value. For the spectrum of a plane both diagnostics are rounding noise; for an
 * edited spectrum they say how far the edit left the space of real planes in {@code [0, 1]}. Judging them is the
 * caller's: the contract's round trip row asks for both below {@code 1e-9 · max(1, max |f|)}.
 *
 * <p>The error before the clamp is bounded by the error after it: for a sample {@code f} in {@code [0, 1]} and an
 * unclamped value {@code x}, {@code |x - f| <= |clamp(x) - f| + overshoot(x)}.
 *
 * @param plane the clamped reconstruction, in the spectrum's source color space
 * @param maxOvershoot the largest distance of an unclamped real value outside {@code [0, 1]}; {@code 0} when none
 *                     was outside
 * @param maxImaginary the largest absolute imaginary residue of a reconstructed sample
 */
public record Inverse(ImagePlane plane, double maxOvershoot, double maxImaginary) {

    public Inverse {
        if (plane == null) {
            throw new IllegalArgumentException("plane must not be null");
        }
        if (!(maxOvershoot >= 0 && maxOvershoot < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("maxOvershoot must be finite and non negative, got " + maxOvershoot);
        }
        if (!(maxImaginary >= 0 && maxImaginary < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("maxImaginary must be finite and non negative, got " + maxImaginary);
        }
        maxOvershoot += 0.0;
        maxImaginary += 0.0;
    }
}
