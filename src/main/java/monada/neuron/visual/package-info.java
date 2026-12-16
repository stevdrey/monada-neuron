/**
 * Experimental, opt in visual geometry contracts of Visual Experiment 1 ({@code visual-geometry/1},
 * {@code docs/specs/visual-geometry-v1.md}, ADR 0053, issues #143 to #150).
 *
 * <p>The package keeps three things apart. <b>Geometry</b> is a {@link monada.neuron.visual.ShapePrimitive}
 * ({@link monada.neuron.visual.Circle}, {@link monada.neuron.visual.Square}, {@link monada.neuron.visual.Triangle},
 * {@link monada.neuron.visual.Composite}) reduced to a canonical {@link monada.neuron.visual.VisualGeometry}.
 * <b>Pose</b> (position, size, rotation) is a {@link monada.neuron.visual.Transform2D}. <b>Pixels</b> are a
 * {@link monada.neuron.visual.BinaryMask}. <b>Color</b> is an {@link monada.neuron.visual.ImagePlane} or an
 * {@link monada.neuron.visual.RgbaImage}, a separate value that no geometry holds. Semantics have no type here: no
 * shape carries a color, a texture or a label, and nothing infers a class from pixels, coefficients or silhouettes.
 *
 * <p><b>Fitting</b> (issue #144). {@link monada.neuron.visual.PrimitiveFitter} explains a square mask as one posed
 * catalogue primitive, or with a host supplied {@link monada.neuron.visual.Annotation} as a composite of exactly the
 * annotated kinds, and returns ranked {@link monada.neuron.visual.ShapeHypothesis} values or a typed
 * {@link monada.neuron.visual.FitResult.Abstain}. A hypothesis is a geometric fit scored by IoU, never a recognized
 * object.
 *
 * <p><b>Contours and distance fields</b> (issue #145). {@link monada.neuron.visual.Contour} is the lossless pixel edge
 * view of a square mask: one outer ring per 8 connected foreground component and one hole ring per enclosed 4
 * connected background component, with a fixed orientation, start vertex and ring order, so equal masks give equal
 * contours. {@link monada.neuron.visual.SignedDistanceField} samples the distance to those rings at pixel centers,
 * negative inside, clamped to {@code ±4} pixels; its sign reproduces the mask. Both are views of pixels, not
 * geometries and never labels.
 *
 * <p><b>Instances</b> (issue #146). A {@link monada.neuron.visual.ShapeInstance} is one placement of a canonical
 * geometry: a shared geometry reference, a pose and a draw order, and nothing else. Its {@code translatedBy},
 * {@code scaledBy} and {@code rotatedBy} operations return a new instance on the same geometry.
 * {@link monada.neuron.visual.InstanceRasterizer} is the one public way to turn a placed shape into pixels; a
 * hypothesis render goes through it. The package keeps no registry of geometries: reuse on exact equality is a caller
 * owned map, and it is in memory only.
 *
 * <p><b>Color planes</b> (issue #147). An {@link monada.neuron.visual.ImagePlane} is a row major {@code double}
 * plane of samples in {@code [0, 1]}, at most 64x64, tagged {@link monada.neuron.visual.ColorSpace#SRGB} or
 * {@link monada.neuron.visual.ColorSpace#LINEAR}. An {@link monada.neuron.visual.RgbaImage} holds four named planes
 * of one size: {@code R}, {@code G}, {@code B} in one color space and a straight, linear alpha. The channels are
 * display primaries with a transfer function, never wavelengths of light. {@link monada.neuron.visual.SrgbCodec} owns
 * the transfer functions of IEC 61966-2-1 and the 8 bit interleaved codec; decoding then encoding is byte exact.
 *
 * <p><b>Spatial spectra</b> (issue #148). {@link monada.neuron.visual.Dft2d} is the scalar reference DFT2D of one
 * plane: separable (rows, then columns), unnormalized forward with a negative exponent, {@code 1 / (W · H)} on the
 * inverse, no window, any size up to 64x64, rectangular and non power of two included. A
 * {@link monada.neuron.visual.Spectrum2D} keeps the full complex plane with its provenance: the
 * {@link monada.neuron.visual.SpatialBasis}, the source {@link monada.neuron.visual.ColorSpace} (never linearized by
 * the transform) and the source {@link monada.neuron.visual.ImageChannel}. Bin {@code (u, v)} is cycles per image
 * width and height, never a frequency of light. {@link monada.neuron.visual.RgbaSpectrum} applies the transform per
 * named channel, and {@link monada.neuron.visual.Inverse} returns the clamped plane with its overshoot and imaginary
 * residue.
 *
 * <p><b>Wavelet pyramids</b> (issue #149). {@link monada.neuron.visual.Haar2d} is the scalar reference multiscale 2D
 * Haar transform of one plane: orthonormal pairs {@code (x0 ± x1) / √2}, rows then columns, recursing on the
 * approximation, at most six levels, power of two sides only (any other size is
 * {@link monada.neuron.visual.VisualRejectionReason#NOT_POWER_OF_TWO}, never padded). A
 * {@link monada.neuron.visual.WaveletPyramid2D} keeps every coefficient in one {@code W · H} array with its basis,
 * source color space and channel; a coefficient is addressed by level (a dyadic scale of {@code 2^j} pixels, never a
 * frequency in Hz), {@link monada.neuron.visual.Subband} orientation and position. Its inverse is exact up to rounding
 * and returns the same {@link monada.neuron.visual.Inverse} diagnostics; {@link monada.neuron.visual.RgbaWaveletPyramid}
 * applies it per named channel.
 *
 * <p><b>Composition</b> (issue #150). A {@link monada.neuron.visual.Layer} joins one
 * {@link monada.neuron.visual.ShapeInstance} to one {@link monada.neuron.visual.Appearance}: a
 * {@link monada.neuron.visual.Fill} ({@link monada.neuron.visual.Flat} sRGB color or
 * {@link monada.neuron.visual.Texture} image) and a straight alpha. {@link monada.neuron.visual.Compositor} paints
 * at most 256 layers into one square {@link monada.neuron.visual.RgbaImage}: coverage by the center rule, draw order
 * by instance ordinal and then list order, source over blending on premultiplied linear color, and straight alpha on
 * the way out. Geometry, pose and appearance stay three separate values that meet only in a layer; a render reads
 * every geometry by reference and adds no label.
 *
 * <p><b>Coordinates.</b> Unit square, origin top left, {@code y} down, pixel centers at {@code (x + 0.5) / N},
 * rotation positive clockwise on screen. Shape parameters are multiples of {@code 2^-12}, and geometry equality is
 * exact on those snapped values.
 *
 * <p><b>Failure model.</b> A malformed value (null, NaN, off the grid, degenerate) is a caller bug and throws
 * {@link java.lang.IllegalArgumentException}. A valid value outside a limit comes back as
 * {@link monada.neuron.visual.Result.Rejected} with a {@link monada.neuron.visual.VisualRejectionReason}. No
 * operation returns a partial result. Everything is bounded (64x64 pixels or bins, 16 parts, 16 holes, 256 layers),
 * immutable, deterministic and single threaded.
 *
 * <p><b>Boundaries.</b> Using the package is the opt in: no stage, no default composition and no other core package
 * refers to it. Nothing here is a {@link monada.neuron.signal.Signal}, extends
 * {@link monada.neuron.model.FrequencyState} or is persisted; durable visual atoms belong to Monada Resonance Store.
 */
package monada.neuron.visual;
