package monada.neuron.evaluation.visual;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the single use test split (contract Section 8.10). A test source outside {@link #ALLOWED} fails this scan
 * when it contains a test split id (one that {@link #ALLOWED_TOKENS} does not grant it), the token
 * {@code FixtureSplit.TEST} or the name of the all splits entry point, anywhere in the file, comments included. It
 * also fails on the forms that reach every split without naming the test split (issue #217):
 * {@code FixtureSplit.values}, {@code FixtureSplit.valueOf}, {@code FixtureSplit.class} (the form of
 * {@code @EnumSource} and {@code EnumSet.allOf}), {@code ManifestRow::split}, {@code manifest().rows()} and the type
 * name {@code VisualFixtureManifest}. A consumer takes its rows from {@code load(split)}, through
 * {@code LoadedFixture.row()}. The scan ignores whitespace, so a token wrapped over two lines is still found. It
 * matches text: it stops accidents, not intent. A manifest held in a {@code var} is one form it does not see.
 */
class FixtureLeakageScanTest {

    private static final String MANIFEST_ROWS = "manifest().rows()";
    private static final String MANIFEST_TYPE = "VisualFixtureManifest";

    /** The forms that reach every split, the test split included, without naming it. */
    private static final Set<String> EVERY_SPLIT_FORMS =
            Set.of("FixtureSplit.values", "FixtureSplit.valueOf", "FixtureSplit.class", "ManifestRow::split",
                    MANIFEST_ROWS, MANIFEST_TYPE);

    /**
     * Files that may name the test split, relative to the repository root. A later issue adds its file here in the
     * same pull request that needs it, where a reviewer sees it.
     */
    private static final List<String> ALLOWED = List.of(
            // Issue #145: H-G2 (contour and SDF inversion) is a lossless check of Section 8.10 and runs on every split.
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/geometry/ContourEvaluationTest.java",
            // Issue #147: the conversion rows of H-A1 are lossless checks of Section 8.10 and run on every split.
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/color/ColorEvaluationTest.java",
            // Issue #148: H-S1 (DFT2D round trip, Parseval, exact bins, reference) is a lossless check of Section 8.10
            // and runs on every split; the reconstructions it also reports read train and validation only.
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/spectral/SpectralEvaluationTest.java",
            // Issue #149: H-S2 (Haar2D round trip, energy, subband gold) is a lossless check of Section 8.10 and runs on
            // every split; the comparison with DFT2D it also reports reads train and validation only.
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/spectral/WaveletEvaluationTest.java",
            // Issue #150: the gold layer replay of the compositor (Section 9.2, composition versus direct mask fill) is
            // a lossless check of Section 8.10 and runs on every split; no fitter runs in it.
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/composition/CompositorFixtureReplayTest.java",
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/CompositeGoldDerivationTest.java",
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/FixtureCataloguePinTest.java",
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/FixtureLeakageScanTest.java",
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/ShapeInstanceFixtureReplayTest.java",
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/VisualFixtureReplayTest.java");

    /**
     * Files that may name some test split ids and nothing else of the test split, relative to the repository root.
     * Issue #143's conformance test pins the witness mask of every gold composite, five of them in the test split.
     * It builds them from its own copy of the gold, selects nothing and scores no algorithm, which is the conformance
     * exemption of Section 8.10. Any other test split id, the split token or the all splits entry point still fails
     * there.
     *
     * <p>The corpus, generator and manifest tests read the manifest to check the manifest itself: row counts, row
     * order, parsing and tampered rows. They score nothing, so they get the manifest tokens and nothing else of the
     * test split.
     */
    private static final Map<String, Set<String>> ALLOWED_TOKENS = Map.of(
            "src/test/java/monada/neuron/visual/VisualGeometryConformanceTest.java",
            Set.of("m-cmp-06", "m-cmp-11", "m-cmp-14", "m-cmp-15", "m-cmp-18"),
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/VisualFixtureCorpusTest.java",
            Set.of(MANIFEST_ROWS, MANIFEST_TYPE),
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/VisualFixtureGeneratorTest.java",
            Set.of(MANIFEST_ROWS, MANIFEST_TYPE),
            "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/VisualFixtureManifestTest.java",
            Set.of(MANIFEST_TYPE));

    private static final String SCAN_ROOTS_PROPERTY = "visualFixtures.scanRoots";

    private final VisualFixtureCorpus corpus = VisualFixtureCorpus.open();
    private final FixtureCatalogue catalogue = new FixtureCatalogue();

    private Set<String> forbiddenTokens() {
        var tokens = new TreeSet<String>();
        tokens.add("FixtureSplit.TEST");
        tokens.add("loadEverySplitForLosslessChecks");
        tokens.addAll(EVERY_SPLIT_FORMS);
        corpus.manifest().rows().stream().filter(row -> row.split() == FixtureSplit.TEST).map(ManifestRow::id)
                .forEach(tokens::add);
        return tokens;
    }

    /** Every {@code file: token} hit under the roots, outside the allow list. */
    private List<String> offenders(List<Path> roots, Set<String> tokens) throws IOException {
        var offenders = new ArrayList<String>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                    if (ALLOWED.stream().anyMatch(allowed -> file.endsWith(Path.of(allowed)))) {
                        continue;
                    }
                    Set<String> permitted = ALLOWED_TOKENS.entrySet().stream()
                            .filter(entry -> file.endsWith(Path.of(entry.getKey()))).map(Map.Entry::getValue)
                            .findFirst().orElse(Set.of());
                    // No token holds whitespace, so dropping it finds a token that was wrapped over two lines.
                    String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)
                            .replaceAll("\\s+", "");
                    for (String token : tokens) {
                        if (!permitted.contains(token) && text.contains(token)) {
                            offenders.add(file + ": " + token);
                        }
                    }
                }
            }
        }
        return offenders;
    }

    @Test
    void noTestSourceOutsideTheAllowListNamesTheTestSplit() throws IOException {
        String property = System.getProperty(SCAN_ROOTS_PROPERTY);
        assertTrue(property != null && !property.isBlank(),
                "the Gradle test task sets " + SCAN_ROOTS_PROPERTY + " from the project layout");
        List<Path> roots = Arrays.stream(property.split(File.pathSeparator)).map(Path::of).toList();

        assertTrue(roots.stream().anyMatch(root -> Files.isRegularFile(root.resolve(
                "monada/neuron/evaluation/visual/FixtureLeakageScanTest.java"))), "the scan reads this module");
        assertEquals(List.of(), offenders(roots, forbiddenTokens()));
    }

    @Test
    void theScanCoversTheTestSplitIdsTheSplitTokenAndTheAllSplitsEntryPoint() {
        Set<String> tokens = forbiddenTokens();

        assertEquals(28 + 2 + 6, tokens.size());
        assertTrue(tokens.contains("m-pos-02"));
        assertFalse(tokens.contains("m-pos-01"));
    }

    @Test
    void aTestSourceThatNamesATestSplitIdFailsTheScan(@TempDir Path root) throws IOException {
        Path clean = root.resolve("CleanTest.java");
        Path leaking = root.resolve("nested/LeakingTest.java");
        Files.createDirectories(leaking.getParent());
        Files.writeString(clean, "class CleanTest { String id = \"m-pos-01\"; }\n");
        Files.writeString(leaking, "class LeakingTest {\n    // scored on m-pos-02\n}\n");

        assertEquals(List.of(leaking + ": m-pos-02"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest { Object split = FixtureSplit.TEST; }\n");
        assertEquals(List.of(leaking + ": FixtureSplit.TEST"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest { Object all = corpus.loadEverySplitForLosslessChecks(); }\n");
        assertEquals(List.of(leaking + ": loadEverySplitForLosslessChecks"),
                offenders(List.of(root), forbiddenTokens()));
    }

    @Test
    void aTestSourceThatReachesEverySplitWithoutNamingTheTestSplitFailsTheScan(@TempDir Path root)
            throws IOException {
        // covers: issue #217, guard 1
        Path leaking = root.resolve("LeakingTest.java");

        Files.writeString(leaking, "class LeakingTest {\n"
                + "    void all() { for (FixtureSplit split : FixtureSplit.values()) corpus.load(split); }\n}\n");
        assertEquals(List.of(leaking + ": FixtureSplit.values"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest { Object held = corpus.load(FixtureSplit.valueOf(name)); }\n");
        assertEquals(List.of(leaking + ": FixtureSplit.valueOf"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest {\n    Object held = corpus.manifest().rows().stream()\n"
                + "            .filter(row -> row.split() != train).toList();\n}\n");
        assertEquals(List.of(leaking + ": manifest().rows()"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest { Object bySplit = groupingBy(ManifestRow::split); }\n");
        assertEquals(List.of(leaking + ": ManifestRow::split"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest {\n    @ParameterizedTest\n"
                + "    @EnumSource(FixtureSplit.class)\n    void scores(FixtureSplit split) { }\n}\n");
        assertEquals(List.of(leaking + ": FixtureSplit.class"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest { Object all = EnumSet.allOf(FixtureSplit.class); }\n");
        assertEquals(List.of(leaking + ": FixtureSplit.class"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest {\n    VisualFixtureManifest held = corpus.manifest();\n"
                + "    Object rows = held.rows();\n}\n");
        assertEquals(List.of(leaking + ": VisualFixtureManifest"), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(leaking, "class LeakingTest {\n    Object held = corpus.manifest()\n"
                + "            .rows();\n    Object all = FixtureSplit\n            .values();\n}\n");
        assertEquals(List.of(leaking + ": FixtureSplit.values", leaking + ": manifest().rows()"),
                offenders(List.of(root), forbiddenTokens()));
    }

    @Test
    void theCorpusTestsMayReadTheManifestRowsAndNothingElseOfTheTestSplit(@TempDir Path root) throws IOException {
        // covers: issue #217, guard 1
        Path corpusTest = root.resolve(
                "monada-neuron-evaluation/src/test/java/monada/neuron/evaluation/visual/VisualFixtureCorpusTest.java");
        Files.createDirectories(corpusTest.getParent());
        Files.writeString(corpusTest, "class VisualFixtureCorpusTest { Object rows = corpus.manifest().rows(); }\n");

        assertEquals(List.of(), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(corpusTest, "class VisualFixtureCorpusTest {\n"
                + "    Object rows = corpus.manifest().rows();\n    Object all = FixtureSplit.values();\n}\n");
        assertEquals(List.of(corpusTest + ": FixtureSplit.values"), offenders(List.of(root), forbiddenTokens()));
    }

    @Test
    void theConformanceTestMayNameItsFiveCompositeIdsAndNothingElseOfTheTestSplit(@TempDir Path root)
            throws IOException {
        // covers: AC-6
        Path conformance = root.resolve("src/test/java/monada/neuron/visual/VisualGeometryConformanceTest.java");
        Files.createDirectories(conformance.getParent());
        Files.writeString(conformance, "class VisualGeometryConformanceTest {\n"
                + "    // m-cmp-06 m-cmp-11 m-cmp-14 m-cmp-15 m-cmp-18\n}\n");

        assertEquals(List.of(), offenders(List.of(root), forbiddenTokens()));

        Files.writeString(conformance, "class VisualGeometryConformanceTest {\n"
                + "    // m-cmp-06 and m-pos-02\n    Object split = FixtureSplit.TEST;\n}\n");
        assertEquals(List.of(conformance + ": FixtureSplit.TEST", conformance + ": m-pos-02"),
                offenders(List.of(root), forbiddenTokens()));
    }

    /**
     * Contract Section 8.8: a layer that reuses a mask id's gold geometry and transform refers to a train mask id, and
     * a texture shares the split of the shape render id that uses it, so no held out fixture reappears in another
     * split through a layer.
     */
    @Test
    void aShapeRenderLayerNeverCarriesAHeldOutFixtureIntoAnotherSplit() {
        var renderer = new FixtureRenderer(catalogue);
        var reused = new HashSet<String>();
        for (FixtureDefinition render : catalogue.definitions()) {
            for (GoldLayer layer : render.layers()) {
                for (FixtureDefinition mask : catalogue.definitions()) {
                    if (mask.shape().equals(Optional.of(layer.geometry()))
                            && mask.transform().equals(Optional.of(layer.transform()))) {
                        reused.add(mask.id());
                        assertEquals(FixtureSplit.TRAIN, renderer.split(mask.id()),
                                render.id() + " reuses " + mask.id());
                    }
                }
                if (layer.fill() instanceof GoldLayer.Texture texture) {
                    assertEquals(renderer.split(render.id()), renderer.split(texture.fixtureId()),
                            render.id() + " uses texture " + texture.fixtureId());
                }
            }
        }
        assertTrue(reused.containsAll(List.of("m-pos-01", "m-pos-09", "m-pos-21", "m-cmp-05")),
                reused.toString());
    }
}
