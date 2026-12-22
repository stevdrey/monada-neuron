package monada.neuron.evaluation.visual;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The fixture corpus {@code visual-fixtures/1}. No image is stored: every load regenerates the pixels and checks them
 * against the frozen manifest, so a caller never receives pixels that do not hash to their row (spec 0013).
 *
 * <p>Every read names its split. The test split is single use and belongs to issue #151; a leakage test fails when
 * another test source names {@link FixtureSplit#TEST}, a test split id or {@link #loadEverySplitForLosslessChecks()}.
 * It also fails on the forms that reach every split without naming one: {@code FixtureSplit.values()},
 * {@code FixtureSplit.valueOf}, {@code FixtureSplit.class}, {@code ManifestRow::split} and the manifest rows read
 * straight from {@link #manifest()}. A consumer takes its rows from {@link #load(FixtureSplit)} through
 * {@link LoadedFixture#row()}.
 */
public final class VisualFixtureCorpus {

    static final String MANIFEST_RESOURCE = "/visual-fixtures-v1/manifest-v1.tsv";

    /** Eight times the largest fixture size, so a 64x64 render can be supersampled 8x8. */
    static final int MAX_COVERAGE_SIZE = 512;

    private final VisualFixtureManifest manifest;
    private final FixtureCatalogue catalogue = new FixtureCatalogue();
    private final FixtureRenderer renderer = new FixtureRenderer(catalogue);
    private final MaskRenderer masks = new MaskRenderer();

    private VisualFixtureCorpus(VisualFixtureManifest manifest) {
        this.manifest = manifest;
    }

    /**
     * Opens the corpus over the committed manifest.
     *
     * @return the corpus
     * @throws IllegalStateException naming the manifest line when the committed manifest is defective
     */
    public static VisualFixtureCorpus open() {
        try (InputStream in = VisualFixtureCorpus.class.getResourceAsStream(MANIFEST_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + MANIFEST_RESOURCE);
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (!text.endsWith("\n")) {
                throw new IllegalStateException("manifest: the last line must end in LF");
            }
            return over(VisualFixtureManifest.parse(
                    Arrays.asList(text.substring(0, text.length() - 1).split("\n", -1))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A corpus over a given manifest, so tests can load against a tampered one. */
    static VisualFixtureCorpus over(VisualFixtureManifest manifest) {
        return new VisualFixtureCorpus(Objects.requireNonNull(manifest, "manifest"));
    }

    /** The frozen manifest. */
    public VisualFixtureManifest manifest() {
        return manifest;
    }

    /**
     * Regenerates and checks the fixtures of one split.
     *
     * @param split the split to load
     * @return the fixtures, by id then size
     * @throws IllegalStateException naming the id and size when regenerated pixels do not hash to their row
     */
    public List<LoadedFixture> load(FixtureSplit split) {
        Objects.requireNonNull(split, "split");
        return load(manifest.rows().stream().filter(row -> row.split() == split).toList());
    }

    /**
     * Regenerates and checks all 240 fixtures. Only for checks that select nothing: the byte replay and the lossless
     * round trips of contract Section 8.10. Scoring anything from this call reads the test split.
     *
     * @return every fixture, by id then size
     * @throws IllegalStateException naming the id and size when regenerated pixels do not hash to their row
     */
    public List<LoadedFixture> loadEverySplitForLosslessChecks() {
        return load(manifest.rows());
    }

    /**
     * The layers of a shape render fixture, in {@code gold_layers} order, which is the draw order (contract Section
     * 8.8). They come from the catalogue the manifest was frozen from, so they are the values the row prints.
     *
     * @param fixture a loaded shape render fixture
     * @return its layers, never empty
     * @throws IllegalArgumentException when {@code fixture} is null or its id has no layers
     */
    public List<GoldLayer> goldLayers(LoadedFixture fixture) {
        List<GoldLayer> layers = definition(fixture).layers();
        if (layers.isEmpty()) {
            throw new IllegalArgumentException("fixture " + fixture.row().id() + " has no gold layers");
        }
        return layers;
    }

    /**
     * The gold geometry of a mask fixture.
     *
     * @param fixture a loaded mask fixture
     * @return its {@code gold_geometry}
     * @throws IllegalArgumentException when {@code fixture} is null or its {@code gold_geometry} is {@code NONE}
     */
    public GoldShape goldShape(LoadedFixture fixture) {
        return definition(fixture).shape().orElseThrow(() -> new IllegalArgumentException(
                "fixture " + fixture.row().id() + " has no gold geometry"));
    }

    /**
     * The analytic render of a gold shape at a pose by the corpus' own renderer, which shares no code with
     * {@code monada.neuron.visual}. A size above the fixture sizes is allowed so a caller can supersample.
     *
     * @param shape the gold shape
     * @param pose the pose, any pose, not only one a fixture uses
     * @param n the raster size, in {@code [1, 512]}
     * @return {@code n * n} bytes in raster order, {@code 0} for background and {@code 255} for foreground
     * @throws IllegalArgumentException when {@code shape} or {@code pose} is null or {@code n} is outside
     *                                  {@code [1, 512]}
     */
    public byte[] goldCoverage(GoldShape shape, GoldTransform pose, int n) {
        if (shape == null || pose == null) {
            throw new IllegalArgumentException("shape and pose must not be null");
        }
        if (n < 1 || n > MAX_COVERAGE_SIZE) {
            throw new IllegalArgumentException("n must be in [1, " + MAX_COVERAGE_SIZE + "], was " + n);
        }
        return masks.renderShape(shape, pose, n);
    }

    private FixtureDefinition definition(LoadedFixture fixture) {
        if (fixture == null) {
            throw new IllegalArgumentException("fixture must not be null");
        }
        return catalogue.find(fixture.row().id()).orElseThrow(() -> new IllegalArgumentException(
                "fixture " + fixture.row().id() + " is not in the catalogue"));
    }

    private List<LoadedFixture> load(List<ManifestRow> rows) {
        var fixtures = new ArrayList<LoadedFixture>(rows.size());
        for (ManifestRow row : rows) {
            FixtureDefinition definition = catalogue.find(row.id()).orElseThrow(() -> new IllegalStateException(
                    "fixture " + row.id() + " at size " + row.size() + " is not in the catalogue"));
            byte[] pixels = renderer.pixels(definition, row.size());
            // The fixture's constructor checks the pixel hash against the row and throws on a mismatch.
            fixtures.add(new LoadedFixture(row, row.size(), row.size(), row.kind().channels(), pixels));
        }
        return List.copyOf(fixtures);
    }
}
