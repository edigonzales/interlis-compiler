import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

class ValidatorBenchmarkProbe {
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "reports" -> {
                if (!verifyReports(Path.of(args[1]))) System.exit(1);
            }
            case "targeted-pairs" -> {
                int scored = Integer.parseInt(args[2]);
                if (scored != 4 && scored != 20) throw new IllegalArgumentException("Expected 4 or 20 scored pairs");
                var selected = Files.readAllLines(Path.of(args[3]));
                if (selected.isEmpty()) throw new IllegalArgumentException("No selected benchmark cells");
                summarizePairs(Path.of(args[1]), scored == 4 ? 1 : 2, scored, selected);
            }
            default -> throw new IllegalArgumentException("Unknown benchmark report operation: " + args[0]);
        }
    }

    private static boolean verifyReports(Path directory) throws Exception {
        System.out.println("workload\tbackend\tpair\tlane\tcommit\tseconds\trss_bytes\texit\tobjects"
                + "\tviolations\tcompleted\tvalid\tobjects_per_second");
        boolean allValid = true;
        var expectedReports = new HashMap<List<String>, JsonObject>();
        var rows = Files.readAllLines(directory.resolve("timing.tsv"));
        if (rows.size() <= 1) throw new IllegalArgumentException("No measurements in " + directory);
        for (var row : rows.subList(1, rows.size())) {
            var fields = row.split("\t", -1);
            var path = directory.resolve(fields[0] + "-" + fields[1])
                    .resolve(fields[2] + "-" + fields[3]).resolve("report.json");
            long objects = 0;
            long violations = 0;
            boolean completed = false;
            double seconds = 0;
            boolean valid;
            try {
                var report = readReport(path);
                completed = report.get("completed").getAsBoolean();
                objects = report.get("objects").getAsLong();
                violations = report.get("violations").getAsLong();
                seconds = Double.parseDouble(fields[5]);
                String status = switch (fields[9]) {
                    case "0" -> "passed";
                    case "5" -> "incomplete";
                    default -> "rejected";
                };
                report.remove("version");
                var expected = expectedReports.putIfAbsent(List.of(fields[0], fields[12]), report);
                valid = completed && Double.isFinite(seconds) && seconds > 0 && Long.parseLong(fields[6]) > 0
                        && Boolean.parseBoolean(fields[8]) && fields[7].equals(fields[9])
                        && fields[9].equals(report.get("exitCode").getAsString())
                        && status.equals(report.get("status").getAsString())
                        && Long.parseLong(fields[10]) == objects && Long.parseLong(fields[11]) == violations
                        && examplesMatch(report, fields[12])
                        && (!fields[0].equals("reference-integrity-2.4") || referenceInputsMatch(report))
                        && (expected == null || expected.equals(report));
            } catch (java.io.IOException | RuntimeException exception) {
                System.err.println(path + ": " + exception);
                valid = false;
            }
            if (!valid) System.err.println("Unexpected run at " + path);
            allValid &= valid;
            System.out.printf(Locale.ROOT, "%s\t%d\t%d\t%b\t%b\t%.2f%n",
                    String.join("\t", List.of(fields).subList(0, 8)), objects, violations, completed, valid,
                    seconds > 0 ? objects / seconds : 0);
        }
        return allValid;
    }

    private static void summarizePairs(Path runs, int warmups, int scored, List<String> selected)
            throws java.io.IOException {
        var cells = new LinkedHashMap<List<String>, Sample[][]>();
        for (var row : Files.readAllLines(runs).stream().skip(1).toList()) {
            var fields = row.split("\t", -1);
            var key = List.of(fields[0], fields[1]);
            var cell = cells.computeIfAbsent(key, ignored -> new Sample[warmups + scored][2]);
            int pair = Integer.parseInt(fields[2]) - 1;
            int lane = switch (fields[3]) {
                case "B" -> 0;
                case "C" -> 1;
                default -> throw new IllegalArgumentException("Unexpected measurement lane " + fields[3]);
            };
            if (pair < 0 || pair >= cell.length || cell[pair][lane] != null || !fields[11].equals("true")) {
                throw new IllegalArgumentException("Invalid paired run " + row);
            }
            int firstLane = pair % 2;
            if (lane != firstLane && cell[pair][firstLane] == null
                    || pair > 0 && (cell[pair - 1][0] == null || cell[pair - 1][1] == null)) {
                throw new IllegalArgumentException("Unexpected lane order in " + row);
            }
            cell[pair][lane] = new Sample(Double.parseDouble(fields[5]), Long.parseLong(fields[6]) / 1048576.0);
        }
        if (cells.size() != selected.size()
                || !cells.keySet().stream().map(cell -> String.join("/", cell)).allMatch(selected::contains)) {
            throw new IllegalArgumentException("Measurements do not match selection: " + cells.keySet());
        }
        System.out.println("| Workload / storage | Baseline time s | Candidate time s | Time R [L, U]"
                + " | Baseline peak RSS MiB | Candidate peak RSS MiB | RSS R [L, U] |");
        System.out.println("| --- | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (var entry : cells.entrySet()) {
            var name = entry.getKey();
            var cell = entry.getValue();
            for (var pair : cell) {
                if (pair[0] == null || pair[1] == null) {
                    throw new IllegalArgumentException("Missing sample in " + name);
                }
            }
            var time = comparison(cell, Sample::seconds, warmups);
            var rss = comparison(cell, Sample::rssMiB, warmups);
            System.out.printf(Locale.ROOT, "| %s | %s | %s | %s | %s | %s | %s |%n",
                    String.join(" / ", name), time.baseline(), time.candidate(), time.fullInterval(),
                    rss.baseline(), rss.candidate(), rss.fullInterval());
        }
    }

    private static Comparison comparison(Sample[][] cell, java.util.function.ToDoubleFunction<Sample> metric,
                                         int warmups) {
        int count = cell.length - warmups;
        var baseline = new double[count];
        var candidate = new double[count];
        var ratios = new double[count];
        for (int i = 0; i < count; i++) {
            baseline[i] = metric.applyAsDouble(cell[i + warmups][0]);
            candidate[i] = metric.applyAsDouble(cell[i + warmups][1]);
            ratios[i] = Math.log(candidate[i] / baseline[i]);
        }
        double mean = Arrays.stream(ratios).average().orElseThrow();
        double squares = Arrays.stream(ratios).map(z -> (z - mean) * (z - mean)).sum();
        double critical = count == 4 ? 3.182446305284263 : 2.093024054408263;
        double margin = critical * Math.sqrt(squares / (count - 1) / count);
        return new Comparison(Math.exp(mean), Math.exp(mean - margin), Math.exp(mean + margin),
                spread(baseline), spread(candidate));
    }

    private static String spread(double[] values) {
        Arrays.sort(values);
        int middle = values.length / 2;
        double median = (values[middle - 1] + values[middle]) / 2;
        return String.format(Locale.ROOT, "%.2f [%.2f, %.2f]", median, values[0], values[values.length - 1]);
    }

    private record Sample(double seconds, double rssMiB) { }

    private record Comparison(double ratio, double lower, double upper, String baseline, String candidate) {
        String fullInterval() {
            return ratio + " [" + lower + ", " + upper + "]";
        }
    }

    private static JsonObject readReport(Path path) throws java.io.IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static boolean referenceInputsMatch(JsonObject report) {
        var inputs = report.getAsJsonArray("inputs");
        if (inputs.size() != 2 || !report.get("scope").getAsString().equals("supplied-dataset")) return false;
        for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i).getAsJsonObject();
            if (!input.get("path").getAsString().endsWith(i == 0 ? "/sector-east.xtf" : "/sector-west.xtf")
                    || !input.get("role").getAsString().equals("primary")
                    || !input.get("format").getAsString().equals("xtf24")) return false;
        }
        return true;
    }

    private static boolean examplesMatch(JsonObject report, String variant) {
        var diagnostics = report.getAsJsonArray("diagnostics");
        var unchecked = report.getAsJsonArray("unchecked");
        boolean truncated = report.get("diagnosticsTruncated").getAsBoolean();
        return variant.isEmpty() && diagnostics.isEmpty() && unchecked.isEmpty() && !truncated;
    }
}
