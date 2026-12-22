// ABOUTME: Tests the composition runner of issue #150: its files, its exit status and that two runs are identical.
// ABOUTME: Checks the report says what the outcome says, without pinning fitter results.
package monada.neuron.evaluation.composition;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompositionRunnerTest {

    @TempDir
    static Path root;

    private static Path first;
    private static Path second;
    private static int firstStatus;
    private static int secondStatus;
    private static String firstOut;

    @BeforeAll
    static void runTwice() {
        first = root.resolve("first");
        second = root.resolve("second");
        var out = new ByteArrayOutputStream();
        firstStatus = new CompositionRunner().execute(new String[] {"--output-dir", first.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), System.err);
        firstOut = out.toString(StandardCharsets.UTF_8);
        secondStatus = new CompositionRunner().execute(new String[] {"--output-dir", second.toString()},
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8), System.err);
    }

    private List<String> names(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void itWritesTheReportTheJsonTheDigestAndOnePngPerShapeRenderAndSize() throws IOException {
        List<String> names = names(first);

        assertEquals(19, names.size(), names.toString());
        assertTrue(names.containsAll(List.of("report.md", "report.json", "digest.txt", "c-shp-01-32.png",
                "c-shp-04-64.png")), names.toString());
        assertEquals(16, names.stream().filter(name -> name.endsWith(".png")).count());
        var duck = ImageIO.read(first.resolve("c-shp-01-64.png").toFile());
        assertEquals(64, duck.getWidth());
        assertEquals(64, duck.getHeight());
    }

    @Test
    void twoRunsWriteIdenticalFilesAndTheSameDigest() throws IOException {
        assertEquals(firstStatus, secondStatus);
        assertEquals(names(first), names(second));
        for (String name : names(first)) {
            assertArrayEquals(Files.readAllBytes(first.resolve(name)), Files.readAllBytes(second.resolve(name)), name);
        }
    }

    @Test
    void theDigestIsPrintedAndIsNotQuotedInTheReport() throws IOException {
        String digest = Files.readString(first.resolve("digest.txt")).strip();

        assertEquals(64, digest.length());
        assertTrue(firstOut.contains("digest " + digest), firstOut);
        assertFalse(Files.readString(first.resolve("report.md")).contains(digest));
        assertFalse(Files.readString(first.resolve("report.json")).contains(digest));
    }

    @Test
    void theExitStatusFollowsTheReport() throws IOException {
        String report = Files.readString(first.resolve("report.md"));
        boolean everythingHolds = !report.contains("FAIL") && !report.contains("NOT DETECTED")
                && !report.contains("| NO |");

        assertTrue(firstStatus == 0 || firstStatus == 1, "status " + firstStatus);
        assertEquals(everythingHolds, firstStatus == 0);
        assertTrue(report.contains("| Gold layer replay (Section 9.2, composition versus direct mask fill) | holds |"));
        assertTrue(report.contains("| Negative controls | all detected |"));
    }

    @Test
    void theReportNeverPrintsAByteCountForAnAllocationAndSaysTheFitterRanFirst() throws IOException {
        String report = Files.readString(first.resolve("report.md"));
        String allocation = report.substring(report.indexOf("## Allocation checks of this runner"));

        assertTrue(allocation.contains("The fitter ran first in this JVM"));
        assertTrue(allocation.contains("| 256 layers, flat, rotated | 64 | "));
        for (String line : allocation.lines().filter(line -> line.startsWith("| ")).skip(2).toList()) {
            assertTrue(line.endsWith("| pass |") || line.endsWith("| FAIL |") || line.endsWith("| not measured |"),
                    line);
        }
    }

    @Test
    void theJsonCarriesTheSameVerdictFieldsAsTheReport() throws IOException {
        String json = Files.readString(first.resolve("report.json"));

        assertTrue(json.startsWith("{\n") && json.endsWith("}\n"));
        assertTrue(json.contains("\"replayHolds\": true"));
        assertTrue(json.contains("\"controlsDetected\": true"));
        assertTrue(json.contains("\"hypothesisHoldsOnValidation\": " + (firstStatus == 0)));
        assertFalse(json.contains("NaN"));
        assertFalse(json.contains("Infinity"));
    }

    @Test
    void aWrongCommandLineIsAUsageError(@TempDir Path unused) {
        var err = new ByteArrayOutputStream();

        int status = new CompositionRunner().execute(new String[] {"--out", unused.toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8));

        assertEquals(2, status);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("Usage: --output-dir"));
    }

    @Test
    void aFixtureFailureIsAnErrorAndNotAFailedCheck(@TempDir Path dir) {
        var err = new ByteArrayOutputStream();

        int status = new CompositionRunner().execute(new String[] {"--output-dir", dir.toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8),
                () -> {
                    throw new IllegalStateException("bad pixel hash");
                });

        assertEquals(2, status);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("bad pixel hash"));
    }

    @Test
    void anOutputDirectoryThatCannotBeCreatedIsAnIoError(@TempDir Path dir) throws IOException {
        Path file = Files.writeString(dir.resolve("a-file"), "x");
        var err = new ByteArrayOutputStream();

        int status = new CompositionRunner().execute(new String[] {"--output-dir", file.resolve("sub").toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8));

        assertEquals(2, status);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("cannot write the report"));
    }
}
