package monada.neuron.evaluation.visual;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisualFixtureCorpusTest {

    private final FixtureDigests digests = new FixtureDigests();
    private final VisualFixtureCorpus corpus = VisualFixtureCorpus.open();

    private ManifestRow withHash(ManifestRow row, String id, String pixelSha256) {
        return new ManifestRow(id, row.size(), row.kind(), row.group(), row.seed(), row.formula(),
                row.goldGeometry(), row.goldTransform(), row.goldAccept(), row.goldAbstain(), row.goldLayers(),
                row.split(), pixelSha256, row.pngBytes(), row.webpLosslessBytes(), row.webpQ75Bytes());
    }

    @Test
    void theCommittedManifestOpensWithItsVersionAndRows() {
        VisualFixtureManifest manifest = corpus.manifest();

        assertEquals("visual-fixtures/1", manifest.version());
        assertEquals("visual-fixtures/1", manifest.splitKey());
        assertEquals(240, manifest.rows().size());
        assertEquals(128, manifest.rows().stream().filter(row -> row.split() == FixtureSplit.TRAIN).count());
        assertEquals(56, manifest.rows().stream().filter(row -> row.split() == FixtureSplit.VALIDATION).count());
    }

    @Test
    void loadingASplitReturnsItsHashCheckedPixelsByIdThenSize() {
        List<LoadedFixture> fixtures = corpus.load(FixtureSplit.VALIDATION);

        assertEquals(56, fixtures.size());
        for (var i = 0; i < fixtures.size(); i++) {
            LoadedFixture fixture = fixtures.get(i);
            ManifestRow row = fixture.row();
            assertEquals(FixtureSplit.VALIDATION, row.split());
            assertEquals(row.size(), fixture.width());
            assertEquals(row.size(), fixture.height());
            assertEquals(row.kind() == FixtureKind.MASK ? 1 : 4, fixture.channels());
            assertEquals(row.size() * row.size() * fixture.channels(), fixture.pixels().length);
            assertEquals(row.pixelSha256(), digests.sha256Hex(fixture.pixels()));
            if (i > 0) {
                ManifestRow previous = fixtures.get(i - 1).row();
                int byId = previous.id().compareTo(row.id());
                assertTrue(byId < 0 || (byId == 0 && previous.size() < row.size()), row.id());
            }
        }
    }

    @Test
    void aLoadedFixtureCopiesItsPixelsInAndOut() {
        LoadedFixture loaded = corpus.load(FixtureSplit.TRAIN).getFirst();
        byte[] expected = loaded.pixels();
        byte[] source = expected.clone();
        var fixture = new LoadedFixture(loaded.row(), loaded.width(), loaded.height(), loaded.channels(), source);

        source[0] ^= 0x7f;
        fixture.pixels()[1] ^= 0x7f;

        assertArrayEquals(expected, fixture.pixels());
    }

    @Test
    void aLoadedFixtureWhoseDimensionsDisagreeWithItsRowCannotBeBuilt() {
        // covers: issue #217, guard 3
        LoadedFixture loaded = corpus.load(FixtureSplit.TRAIN).getFirst();
        ManifestRow row = loaded.row();
        int size = row.size();
        int channels = row.kind().channels();
        byte[] pixels = loaded.pixels();

        assertEquals("fixture " + row.id() + " at size " + size + " cannot be " + (size + 1) + " by " + size
                        + " with " + channels + " channels",
                assertThrows(IllegalArgumentException.class,
                        () -> new LoadedFixture(row, size + 1, size, channels, pixels)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> new LoadedFixture(row, size, size - 1, channels, pixels));
        assertThrows(IllegalArgumentException.class, () -> new LoadedFixture(row, size, size, channels + 1, pixels));
        assertEquals("fixture " + row.id() + " at size " + size + " needs " + pixels.length + " pixel bytes, got "
                        + (pixels.length - 1),
                assertThrows(IllegalArgumentException.class, () -> new LoadedFixture(row, size, size, channels,
                        Arrays.copyOf(pixels, pixels.length - 1))).getMessage());
    }

    @Test
    void aLoadedFixtureWhoseForgedRowOverflowsTheByteCountCannotBeBuilt() {
        ManifestRow row = corpus.load(FixtureSplit.TRAIN).getFirst().row();
        var huge = new ManifestRow(row.id(), 65536, row.kind(), row.group(), row.seed(), row.formula(),
                row.goldGeometry(), row.goldTransform(), row.goldAccept(), row.goldAbstain(), row.goldLayers(),
                row.split(), row.pixelSha256(), row.pngBytes(), row.webpLosslessBytes(), row.webpQ75Bytes());

        assertThrows(ArithmeticException.class,
                () -> new LoadedFixture(huge, 65536, 65536, huge.kind().channels(), new byte[0]));
    }

    @Test
    void aLoadedFixtureWhosePixelsDoNotHashToItsRowCannotBeBuilt() {
        // covers: issue #217, guard 3
        LoadedFixture loaded = corpus.load(FixtureSplit.TRAIN).getFirst();
        byte[] pixels = loaded.pixels();
        pixels[0] ^= 0x7f;

        var mismatch = assertThrows(IllegalStateException.class, () -> new LoadedFixture(loaded.row(),
                loaded.width(), loaded.height(), loaded.channels(), pixels));

        assertEquals("fixture " + loaded.row().id() + " at size " + loaded.row().size()
                + " regenerated to pixel hash " + digests.sha256Hex(pixels) + " but its manifest row says "
                + loaded.row().pixelSha256(), mismatch.getMessage());
    }

    @Test
    void twoLoadedFixturesWithEqualRowsAndEqualBytesAreEqual() {
        // covers: issue #217, guard 3
        List<LoadedFixture> first = corpus.load(FixtureSplit.TRAIN);
        List<LoadedFixture> second = corpus.load(FixtureSplit.TRAIN);

        assertEquals(first, second);
        assertEquals(first.getFirst().hashCode(), second.getFirst().hashCode());
        assertNotEquals(first.get(0), first.get(1));
    }

    @Test
    void aFixtureWhosePixelsDoNotHashToItsRowIsNeverReturned() {
        var rows = new ArrayList<>(corpus.manifest().rows());
        int at = rows.indexOf(rows.stream().filter(row -> row.id().equals("m-pos-06") && row.size() == 64)
                .findFirst().orElseThrow());
        rows.set(at, withHash(rows.get(at), "m-pos-06", "0".repeat(64)));
        VisualFixtureCorpus tampered = VisualFixtureCorpus.over(VisualFixtureManifest.of(rows));

        var mismatch = assertThrows(IllegalStateException.class, () -> tampered.load(FixtureSplit.VALIDATION));

        assertTrue(mismatch.getMessage().startsWith("fixture m-pos-06 at size 64 regenerated to pixel hash "),
                mismatch.getMessage());
        assertEquals(128, tampered.load(FixtureSplit.TRAIN).size());
    }

    @Test
    void aRowWhoseIdIsNotInTheCatalogueIsRejected() {
        ManifestRow first = corpus.manifest().rows().stream().filter(row -> row.split() == FixtureSplit.TRAIN)
                .findFirst().orElseThrow();
        VisualFixtureCorpus unknown = VisualFixtureCorpus.over(
                VisualFixtureManifest.of(List.of(withHash(first, "m-pos-99", first.pixelSha256()))));

        var missing = assertThrows(IllegalStateException.class, () -> unknown.load(FixtureSplit.TRAIN));

        assertEquals("fixture m-pos-99 at size " + first.size() + " is not in the catalogue", missing.getMessage());
    }

    @Test
    void aLoadMustNameItsSplit() {
        assertThrows(NullPointerException.class, () -> corpus.load(null));
    }

    private LoadedFixture validation(String id, int size) {
        return corpus.load(FixtureSplit.VALIDATION).stream()
                .filter(fixture -> fixture.row().id().equals(id) && fixture.row().size() == size).findFirst()
                .orElseThrow();
    }

    @Test
    void theGoldLayersOfAShapeRenderIdAreTheOnesItsRowPrints() {
        LoadedFixture duck = validation("c-shp-01", 32);

        List<GoldLayer> layers = corpus.goldLayers(duck);

        assertEquals(3, layers.size());
        assertEquals(duck.row().goldLayers(), String.join(" | ", layers.stream().map(GoldLayer::print).toList()));
    }

    @Test
    void theGoldShapeOfAMaskIdIsTheOneItsRowPrints() {
        LoadedFixture twoSquares = validation("m-cmp-23", 64);

        assertEquals(twoSquares.row().goldGeometry(), corpus.goldShape(twoSquares).print());
    }

    @Test
    void theGoldCoverageOfAMaskIdAtItsGoldPoseIsItsStoredPixels() {
        for (int size : new int[] {32, 64}) {
            LoadedFixture twoSquares = validation("m-cmp-23", size);
            var poseOne = new GoldTransform(0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x0.0p0);
            assertEquals(poseOne.print(), twoSquares.row().goldTransform());

            assertArrayEquals(twoSquares.pixels(), corpus.goldCoverage(corpus.goldShape(twoSquares), poseOne, size));
        }
    }

    @Test
    void theGoldCoverageMayBeLargerThanAFixtureSoACallerCanSupersample() {
        GoldShape shape = corpus.goldShape(validation("m-cmp-23", 64));
        var identity = new GoldTransform(0, 0, 1, 0);

        byte[] coverage = corpus.goldCoverage(shape, identity, 512);

        assertEquals(512 * 512, coverage.length);
        // Two squares side by side fill the middle half of the unit square: rows 128 to 383 of 512.
        assertEquals(512 * 256, (int) java.util.stream.IntStream.range(0, coverage.length)
                .filter(i -> coverage[i] != 0).count());
        assertTrue(java.util.stream.IntStream.range(0, coverage.length)
                .allMatch(i -> coverage[i] == 0 || coverage[i] == (byte) 255));
    }

    @Test
    void theGoldAccessorsRejectAFixtureWithoutThatGoldAndABadSize() {
        LoadedFixture mask = validation("m-cmp-23", 64);
        LoadedFixture render = validation("c-shp-01", 64);
        GoldShape shape = corpus.goldShape(mask);
        var identity = new GoldTransform(0, 0, 1, 0);

        assertThrows(IllegalArgumentException.class, () -> corpus.goldLayers(mask));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldShape(render));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldLayers(null));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldShape(null));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldCoverage(null, identity, 64));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldCoverage(shape, null, 64));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldCoverage(shape, identity, 0));
        assertThrows(IllegalArgumentException.class, () -> corpus.goldCoverage(shape, identity, 513));
    }

    private static final String CRLF_DEFECT = ": found a carriage return; the manifest must use LF line ends, not CRLF."
            + " .gitattributes pins eol=lf, but git keeps a file that was checked out with core.autocrlf=true before"
            + " the pin: delete monada-neuron-evaluation/src/main/resources/visual-fixtures-v1/manifest-v1.tsv and"
            + " run git checkout -- on that path";

    /** The text of the committed manifest file itself, not a text rebuilt from the parsed manifest. */
    private String committedText() throws IOException {
        try (InputStream in = VisualFixtureCorpus.class.getResourceAsStream(VisualFixtureCorpus.MANIFEST_RESOURCE)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private InputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theCommittedManifestTextReadsBackToTheCommittedManifest() throws IOException {
        String text = committedText();

        assertEquals(String.join("\n", corpus.manifest().lines()) + "\n", text);
        assertEquals(corpus.manifest(), VisualFixtureCorpus.manifestOf(text));
    }

    @Test
    void aManifestCheckedOutWithCrlfLineEndsIsRejectedWithAMessageThatNamesTheLineEndingAndTheRemedy()
            throws IOException {
        // covers: issue #218. This is the file a Windows checkout with core.autocrlf=true would hold.
        String crlf = committedText().replace("\n", "\r\n");

        var defect = assertThrows(IllegalStateException.class, () -> VisualFixtureCorpus.manifestOf(crlf));

        assertEquals("manifest line 1" + CRLF_DEFECT, defect.getMessage());
    }

    @Test
    void theReaderThatOpenUsesRejectsCrlfBytesAndAcceptsTheCommittedBytes() throws IOException {
        // covers: issue #218. open() only finds the resource and hands its stream to read.
        String text = committedText();

        var defect = assertThrows(IllegalStateException.class,
                () -> VisualFixtureCorpus.read(bytes(text.replace("\n", "\r\n"))));

        assertEquals("manifest line 1" + CRLF_DEFECT, defect.getMessage());
        assertEquals(corpus.manifest(), VisualFixtureCorpus.read(bytes(text)).manifest());
        assertEquals("missing resource " + VisualFixtureCorpus.MANIFEST_RESOURCE,
                assertThrows(IllegalStateException.class, () -> VisualFixtureCorpus.read(null)).getMessage());
    }

    @Test
    void aSingleCrlfLineEndIsRejectedAtItsOwnLine() {
        // covers: issue #218
        List<String> lines = new ArrayList<>(corpus.manifest().lines());
        lines.set(6, lines.get(6) + "\r");
        String text = String.join("\n", lines) + "\n";

        var defect = assertThrows(IllegalStateException.class, () -> VisualFixtureCorpus.manifestOf(text));

        assertEquals("manifest line 7" + CRLF_DEFECT, defect.getMessage());
    }

    @Test
    void aCarriageReturnWithNoLfAfterItIsADamagedRowAndNotALineEndingProblem() {
        // covers: issue #218. A check for the pair CR LF alone would let this one through, and core.autocrlf never
        // writes a carriage return without an LF, so the message must not send the reader to their git settings.
        List<String> lines = new ArrayList<>(corpus.manifest().lines());
        String line = lines.get(6);
        lines.set(6, line.substring(0, line.length() / 2) + "\r" + line.substring(line.length() / 2));
        String text = String.join("\n", lines) + "\n";

        var defect = assertThrows(IllegalStateException.class, () -> VisualFixtureCorpus.manifestOf(text));

        assertEquals("manifest line 7: found a carriage return with no LF after it; the row is damaged"
                + " (the manifest holds no carriage return)", defect.getMessage());
    }

    @Test
    void aCarriageReturnAtTheVeryEndOfTheTextIsADamagedRow() {
        String text = String.join("\n", corpus.manifest().lines()) + "\r";

        var defect = assertThrows(IllegalStateException.class, () -> VisualFixtureCorpus.manifestOf(text));

        assertTrue(defect.getMessage().endsWith(": found a carriage return with no LF after it; the row is damaged"
                + " (the manifest holds no carriage return)"), defect.getMessage());
    }

    @Test
    void aManifestWhoseLastLineHasNoLfIsRejected() throws IOException {
        String text = committedText();

        var defect = assertThrows(IllegalStateException.class,
                () -> VisualFixtureCorpus.manifestOf(text.substring(0, text.length() - 1)));

        assertEquals("manifest: the last line must end in LF", defect.getMessage());
    }
}
