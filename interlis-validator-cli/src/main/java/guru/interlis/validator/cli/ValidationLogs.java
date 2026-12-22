package guru.interlis.validator.cli;

import com.google.gson.JsonObject;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.SemanticGraph;
import guru.interlis.validation.DatasetScope;
import guru.interlis.validation.ValidationDiagnostic;
import guru.interlis.validation.ValidationDiagnosticSink;
import guru.interlis.validation.ValidationReport;

import javax.xml.stream.XMLStreamException;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** One synchronous run. Only complete log files, including explicit interruption reports, are published. */
final class ValidationLogs implements ValidationDiagnosticSink, AutoCloseable {
    private final List<Target> targets = new ArrayList<>();
    private final Set<Path> inputs = new HashSet<>();
    private final long start = System.nanoTime();
    private BufferedWriter text;
    private IliVErrorsWriter xtf;
    private SemanticGraph graph;
    private boolean discarded;
    java.util.function.Function<ValidationDiagnostic,String> messages = ValidationDiagnostic::message;

    void discardFindings(ValidatorOptions options, Path cwd, DatasetScope scope) throws IOException {
        close();
        discarded = true;
        targets.clear();
        text = null;
        xtf = null;
        open(options, cwd, scope);
    }

    void open(ValidatorOptions options, Path cwd, DatasetScope scope) {
        try {
            options.primary().forEach(path -> protect(cwd.resolve(path).normalize()));
            options.plugins().forEach(path -> protect(cwd.resolve(path).normalize()));
            options.configuration().source().filter(name -> !name.contains(":")).ifPresent(name -> protect(cwd.resolve(name)));
            options.configuration().catalogs().forEach(dir -> protect(cwd.resolve(dir).resolve("ilidata.xml")));
            if (options.log().isPresent()) text = stage(cwd.resolve(options.log().get()));
            if (options.xtfLog().isPresent()) xtf = new IliVErrorsWriter(stage(cwd.resolve(options.xtfLog().get())));
            checkTargets();
        } catch (IOException | XMLStreamException failure) {
            throw new WriteFailure(failure);
        }
        event("Info", "interlis-validator " + ValidationOutput.versionString() + " started " + Instant.now()
                + " scope=" + scope + " storage=" + options.storage()
                + " strictCharset=" + options.has("--strict-charset"), null, new JsonObject());
        options.primary().forEach(path -> input("PRIMARY", cwd.resolve(path).normalize()));
        options.models().forEach(name -> info("Requested model " + name));
    }

    private BufferedWriter stage(Path path) throws IOException {
        var absolute = path.toAbsolutePath();
        if (absolute.getFileName() == null) throw new IOException("Expected log file: " + path);
        var parent = absolute.getParent().toRealPath();
        var target = parent.resolve(absolute.getFileName());
        // A header error can stop the run before the repository loader even opens the model.
        var name = target.getFileName().toString().toLowerCase(Locale.ROOT);
        if ((name.endsWith(".ili") || name.equals("ilimodels.xml") || name.endsWith(".ini") || name.equals("ilidata.xml")) && Files.exists(target)) {
            throw new IOException("Cannot overwrite a model or repository index: " + target);
        }
        var temporary = Files.createTempFile(parent, ".interlis-validator-", ".tmp");
        var file = new Target(target, temporary);
        targets.add(file);
        file.writer = Files.newBufferedWriter(temporary);
        return file.writer;
    }

    void protect(Path input) {
        var path = input.toAbsolutePath();
        if (Files.notExists(path) && Files.isDirectory(path.getParent())) {
            try {
                path = path.getParent().toRealPath().resolve(path.getFileName());
            } catch (IOException failure) {
                throw new WriteFailure(failure);
            }
        }
        inputs.add(path);
    }

    private void checkTargets() throws IOException {
        if (targets.size() == 2 && targets.getFirst().matches(targets.getLast().path)) {
            throw new IOException("Log files must be distinct");
        }
        for (var target : targets) {
            var path = target.path;
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Expected regular log file without symbolic link: " + path);
            }
            for (var input : inputs) {
                if (target.matches(input)) throw new IOException("Cannot overwrite input file: " + input);
            }
        }
    }

    private void input(String role, Path path) {
        var details = new JsonObject();
        details.addProperty("role", role);
        event("Info", role + " input", path, details);
    }

    void header(ValidationInput input) {
        protect(input.path());
        if (input.role() == guru.interlis.validation.InputRole.REFERENCE) input("REFERENCE", input.path());
        input.header().models().forEach((name, version) -> event("DetailInfo",
                input.format() + " model " + name + version.map(v -> " " + v).orElse(""), input.path(), new JsonObject()));
    }

    void models(SemanticGraph graph) {
        this.graph = graph;
        if (xtf != null) xtf.models(graph);
        for (var id : graph.models()) {
            if (graph.symbol(id).orElseThrow() instanceof ModelSymbol model) {
                info("Compiled model " + model.name().value() + " " + model.modelVersion());
            }
        }
    }

    @Override
    public void accept(ValidationDiagnostic diagnostic) {
        try {
            String message = messages.apply(diagnostic);
            if (text != null) line(ValidationOutput.textDiagnostic(diagnostic, graph, message));
            if (xtf != null) xtf.diagnostic(diagnostic, graph, message);
        } catch (IOException | XMLStreamException failure) {
            throw new WriteFailure(failure);
        }
    }

    void failure(JsonObject result, List<String> messages, String code, Path path, long violations,
                 int line, int column) {
        for (var message : messages) {
            var details = new JsonObject();
            details.addProperty("phase", result.get("phase").getAsString());
            if (code != null) details.addProperty("code", code);
            if (line > 0) details.addProperty("line", line);
            if (column > 0) details.addProperty("column", column);
            event("Error", result.get("phase").getAsString() + ": " + (code == null ? "" : code + " ") + message,
                    path, details);
        }
        finish(result, violations, null, null);
    }

    void report(JsonObject result, ValidationReport report, List<String> gaps) {
        for (var gap : gaps) event("Warning", "Unchecked: " + gap, null, new JsonObject());
        finish(result, report.detectedViolations(), report.inspectedObjects(), gaps.size());
    }

    private void finish(JsonObject result, long violations, Long objects, Integer unchecked) {
        var summary = result.deepCopy();
        // Each input already has its own record. Keep the final record independent of input count.
        summary.remove("inputs");
        if (!discarded) summary.addProperty("violations", violations);
        if (objects != null) summary.addProperty("objects", objects);
        if (unchecked != null) summary.addProperty("uncheckedCount", unchecked);
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        summary.addProperty("durationMs", elapsed);
        String state = objects == null ? "Interrupted" : unchecked > 0 ? "Incomplete checks" : "Completed";
        event("Info", state + " status=" + result.get("status").getAsString() + " exitCode=" + result.get("exitCode")
                + " phase=" + result.get("phase").getAsString() + (discarded ? "" : " violations=" + violations)
                + (objects == null ? "" : " objects=" + objects + " unchecked=" + unchecked)
                + " durationMs=" + elapsed, null, summary);
        try {
            if (xtf != null) xtf.finish();
            for (var file : targets) file.writer.close();
            checkTargets();
            for (var file : targets) {
                Files.move(file.temporary, file.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                file.published = true;
            }
        } catch (IOException | XMLStreamException failure) {
            throw new WriteFailure(failure);
        }
    }

    private void info(String message) {
        event("Info", message, null, new JsonObject());
    }

    private void event(String type, String message, Path path, JsonObject details) {
        try {
            if (text != null) line(type + " " + message + (path == null ? "" : " | " + path));
            if (xtf != null) xtf.event(type, message, path, details);
        } catch (IOException | XMLStreamException failure) {
            throw new WriteFailure(failure);
        }
    }

    private void line(String value) throws IOException {
        text.write(escaped(value, false));
        text.newLine();
    }

    /** Preserve control characters as JSON-compatible escapes, including C1 and isolated UTF-16 surrogates. */
    static String escaped(String value, boolean asciiOnly) {
        StringBuilder result = null;
        int start = 0;
        for (int i = 0; i < value.length();) {
            int c = asciiOnly ? value.charAt(i) : value.codePointAt(i);
            if (asciiOnly && c > 126 || Character.isISOControl(c) || c == 0xfffe || c == 0xffff
                    || Character.getType(c) == Character.SURROGATE) {
                if (result == null) result = new StringBuilder();
                result.append(value, start, i).append("\\u").append(java.util.HexFormat.of().toHexDigits((char) c));
                start = i + 1;
            }
            i += Character.charCount(c);
        }
        return result == null ? value : result.append(value, start, value.length()).toString();
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        for (var target : targets) {
            if (target.published) continue;
            try {
                try {
                    if (target.writer != null) target.writer.close();
                } finally {
                    Files.deleteIfExists(target.temporary);
                }
            } catch (IOException problem) {
                if (failure == null) failure = problem;
                else failure.addSuppressed(problem);
            }
        }
        if (failure != null) throw failure;
    }

    private static final class Target {
        final Path path;
        final Path temporary;
        BufferedWriter writer;
        boolean published;

        Target(Path path, Path temporary) {
            this.path = path;
            this.temporary = temporary;
        }

        boolean matches(Path other) throws IOException {
            if (path.equals(other)) return true;
            if (Files.exists(path) && Files.exists(other)) return Files.isSameFile(path, other);
            // For new targets, use the staged file to check the directory's case sensitivity.
            if (!path.getParent().equals(other.getParent())
                    || !path.getFileName().toString().equalsIgnoreCase(other.getFileName().toString())) return false;
            var upper = temporary.resolveSibling(temporary.getFileName().toString().toUpperCase(Locale.ROOT));
            return Files.exists(upper) && Files.isSameFile(temporary, upper);
        }
    }

    static final class WriteFailure extends RuntimeException {
        WriteFailure(Exception cause) { super("Cannot write validation log: " + cause.getMessage(), cause); }
    }
}
