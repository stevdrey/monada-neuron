import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/**
 * Share of StrictMath sin and cos in the JFR recordings of {@code run-jmh.sh hotspots} (issue #231): CPU samples and
 * sampled allocation weight of the benchmark thread with a sin, cos or argument reduction frame on the stack.
 *
 * <p>{@code java TrigShare.java <output dir>/jfr}
 */
class TrigShare {

    public static void main(String[] args) throws Exception {
        System.out.println("case\tsamples\tcpu share\tallocation share");
        try (var files = Files.walk(Path.of(args[0]))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".jfr")).sorted().toList()) {
                report(file);
            }
        }
    }

    private static void report(Path file) throws Exception {
        long samples = 0;
        long trigSamples = 0;
        long weight = 0;
        long trigWeight = 0;
        try (var recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                RecordedEvent event = recording.readEvent();
                boolean cpu = event.getEventType().getName().equals("jdk.ExecutionSample");
                boolean allocation = event.getEventType().getName().equals("jdk.ObjectAllocationSample");
                if (!cpu && !allocation || event.getStackTrace() == null
                        || !event.getThread(cpu ? "sampledThread" : "eventThread").getJavaName().contains("jmh-worker")) {
                    continue;
                }
                boolean trig = event.getStackTrace().getFrames().stream().anyMatch(TrigShare::isTrig);
                if (cpu) {
                    samples++;
                    trigSamples += trig ? 1 : 0;
                } else {
                    weight += event.getLong("weight");
                    trigWeight += trig ? event.getLong("weight") : 0;
                }
            }
        }
        System.out.printf(Locale.ROOT, "%s\t%d\t%.1f%%\t%.1f%%%n", file.getParent().getFileName(), samples,
                100.0 * trigSamples / Math.max(1, samples), 100.0 * trigWeight / Math.max(1, weight));
    }

    private static boolean isTrig(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        String method = frame.getMethod().getName();
        return type.matches("java\\.lang\\.FdLibm.(Sin|Cos|RemPio2|KernelRemPio2)")
                || type.equals("java.lang.StrictMath") && (method.equals("sin") || method.equals("cos"));
    }
}
