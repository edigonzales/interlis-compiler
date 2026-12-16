package guru.interlis.cli;

import com.google.gson.JsonParser;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliApplicationTest {
    private static final Path TESTDATA = Path.of(System.getProperty("testdata.dir"));

    @TempDir
    Path tempDir;

    @Test
    void versionInTextAndJson() {
        Run version = run("version");
        assertEquals(0, version.result().exitCode());
        assertTrue(version.out().contains("INTERLIS 2.3, 2.4"));
        assertTrue(version.out().contains("api: 0.23"));
        assertTrue(version.out().contains("diagnostics: interlis-diagnostics/v4"));
        assertTrue(version.out().contains("protocol: interlis.compiler/3.1"));
        assertTrue(version.out().contains("format: 2.0"));
        assertTrue(version.out().contains("diagram: 1.0"));
        Run json = run("version", "--json");
        assertEquals(0, json.result().exitCode());
        assertTrue(json.out().contains("\"tool\":\"interlis-compiler\""));
        assertTrue(json.out().contains("\"apiVersion\":\"0.23\""));
        assertTrue(json.out().contains("\"diagnosticCatalogVersion\":\"interlis-diagnostics/v4\""));
        assertTrue(json.out().contains("\"protocol\":\"interlis.compiler/3.1\""));
        assertTrue(json.out().contains("\"formatVersion\":\"2.0\""));
        assertTrue(json.out().contains("\"diagramSchemaVersion\":\"1.0\""));
    }

    @Test
    void checkPositiveAndNegativeModels() {
        Run positive = run("check",
                TESTDATA.resolve("models/base24.ili").toString(),
                TESTDATA.resolve("models/survey24.ili").toString());
        assertEquals(0, positive.result().exitCode(), positive.err());
        assertEquals(CliTermination.SUCCESS, positive.result().termination());

        Run negative = run("check", "--quiet", TESTDATA.resolve("models/broken24.ili").toString());
        assertEquals(1, negative.result().exitCode());
        assertEquals(CliTermination.SOURCE_REJECTED, negative.result().termination());
        assertTrue(negative.err().startsWith("Error: "), negative.err());
        assertFalse(negative.err().contains("[ILI-"), negative.err());
        assertFalse(negative.result().diagnostics().isEmpty());
    }

    @Test
    void checkJsonReportsStructuredCompilerRejections() throws Exception {
        Path headerOnly = tempDir.resolve("header.ili");
        Files.writeString(headerOnly, "INTERLIS 2.4;");
        Run sourceErrors = run("check", "--json", "--no-cache",
                TESTDATA.resolve("models/broken24.ili").toString());
        Run missingInput = run("check", "--json", "--no-cache", headerOnly.toString());
        for (var entry : Map.of("SOURCE_ERRORS", sourceErrors, "MISSING_INPUT", missingInput).entrySet()) {
            Run rejected = entry.getValue();
            assertEquals(1, rejected.result().exitCode(), rejected.err());
            var json = JsonParser.parseString(rejected.out()).getAsJsonObject();
            var rejection = json.getAsJsonObject("rejection");
            assertEquals(List.of(entry.getKey()), rejection.getAsJsonArray("reasons").asList().stream()
                    .map(reason -> reason.getAsString()).toList());
            assertTrue(rejection.getAsJsonArray("unsupportedFeatureIds").isEmpty());
            assertFalse(json.getAsJsonArray("diagnostics").isEmpty());
        }

        Run accepted = run("check", "--json", "--no-cache", TESTDATA.resolve("models/base24.ili").toString());
        assertEquals(0, accepted.result().exitCode(), accepted.err());
        var json = JsonParser.parseString(accepted.out()).getAsJsonObject();
        assertEquals("ok", json.get("status").getAsString());
        assertFalse(json.has("rejection"));
    }

    @Test
    void overflowingTextLengthIsAJsonSourceRejectionAtTheLiteral() throws Exception {
        var file = tempDir.resolve("model.ili");
        var input = "INTERLIS 2.4; MODEL M AT \"x\" VERSION \"1\" = DOMAIN D=TEXT*2147483648; END M.";
        Files.writeString(file, input);
        var failure = run("compile", "--json", "--offline", "--no-cache", file.toString());
        assertEquals(CliTermination.SOURCE_REJECTED, failure.result().termination());
        assertEquals(1, failure.result().exitCode());
        var response = JsonParser.parseString(failure.out()).getAsJsonObject();
        var rejection = response.getAsJsonObject("rejection");
        assertEquals("SOURCE_ERRORS", rejection.getAsJsonArray("reasons").get(0).getAsString());
        assertEquals(1, rejection.getAsJsonArray("reasons").size());
        assertTrue(rejection.getAsJsonArray("unsupportedFeatureIds").isEmpty());
        var diagnostic = response.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertEquals("ILI-SYN-0002", diagnostic.get("code").getAsString());
        var span = diagnostic.getAsJsonObject("range");
        assertEquals("2147483648", input.substring(span.get("startOffset").getAsInt(), span.get("endOffset").getAsInt()));

        Files.writeString(file, input.replace("2147483648", "2147483647"));
        var repaired = run("compile", "--json", "--offline", "--no-cache", file.toString());
        assertEquals(CliTermination.SUCCESS, repaired.result().termination());
        assertTrue(JsonParser.parseString(repaired.out()).getAsJsonObject().getAsJsonArray("diagnostics").isEmpty());
    }

    @Test
    void missingImportIsReportedAsMissingInput() throws Exception {
        Path index = tempDir.resolve("index.xml");
        Files.writeString(index, "<TRANSFER>" + RepositoryCliContractTest.entry("1", "dep.ili") + "</TRANSFER>");
        Run run = run("check", "--root", "Survey", "--repository", index.toString(), "--no-cache",
                TESTDATA.resolve("models/survey24.ili").toString());
        assertEquals(1, run.result().exitCode());
        assertTrue(run.err().contains("could not be found"), run.err());
        assertTrue(run.result().diagnostics().stream().anyMatch(d -> d.code().value().equals("ILI-RES-0001")));
    }

    @Test
    void diagramExportUsesCheckedSchema() {
        Run run = run("diagram", "--root", "Survey", "--format", "mermaid",
                TESTDATA.resolve("models/base24.ili").toString(),
                TESTDATA.resolve("models/survey24.ili").toString());
        assertEquals(0, run.result().exitCode(), run.err());
        assertTrue(run.out().contains("classDiagram"));
        assertTrue(run.out().contains("Building"));
        assertTrue(run.out().contains("class N1[\"Building\"]"));
        assertTrue(run.out().contains("class N4[\"BaseBuilding\"]"));
        assertTrue(run.out().contains("N1 \"building 0..1\" -- \"ownerRole 1\" N4 : OwnerLink"));
        assertFalse(run.out().contains("[\"OwnerLink\"]"));

        Run plant = run("diagram", "--root", "Survey", "--format", "plantuml",
                TESTDATA.resolve("models/base24.ili").toString(),
                TESTDATA.resolve("models/survey24.ili").toString());
        assertEquals(0, plant.result().exitCode(), plant.err());
        assertTrue(plant.out().contains("N1 \"building 0..1\" -- \"ownerRole 1\" N4 : OwnerLink"));
        assertFalse(plant.out().contains("class \"OwnerLink\""));

        Run json = run("diagram", "--root", "Survey", "--format", "json",
                TESTDATA.resolve("models/base24.ili").toString(),
                TESTDATA.resolve("models/survey24.ili").toString());
        assertEquals(0, json.result().exitCode(), json.err());
        assertTrue(JsonParser.parseString(json.out()).getAsJsonObject().getAsJsonArray("nodes").asList().stream()
                .map(node -> node.getAsJsonObject())
                .anyMatch(node -> node.get("label").getAsString().equals("OwnerLink")
                        && node.get("kind").getAsString().equals("ASSOCIATION")));
    }

    @Test
    void formatWritesStdoutChecksAndWritesAtomically() throws Exception {
        Path file = tempDir.resolve("model.ili");
        String input = "INTERLIS 2.4;\nMODEL M AT \"x\" VERSION \"1\" =\nTOPIC T =\n"
                + "CLASS C =\nvalue : TEXT*10;\nEND C;\nEND T;\nEND M.\n";
        Files.writeString(file, input);

        Run stdout = run("format", "--indent", "4", "--line-ending", "lf", file.toString());
        assertEquals(0, stdout.result().exitCode(), stdout.err());
        assertTrue(stdout.out().contains("    TOPIC T ="));
        assertFalse(stdout.out().contains("\r"));

        Run check = run("format", "--check", file.toString());
        assertEquals(1, check.result().exitCode());
        assertEquals(CliTermination.FORMAT_CHECK_FAILED, check.result().termination());
        assertEquals(input, Files.readString(file));

        Run write = run("format", "--write", file.toString());
        assertEquals(0, write.result().exitCode(), write.err());
        assertTrue(Files.readString(file).contains("  TOPIC T ="));
        assertTrue(Files.readString(file).contains("      value : TEXT*10;"));

        Run clean = run("format", "--check", file.toString());
        assertEquals(0, clean.result().exitCode(), clean.err());
    }

    @Test
    void formatWidthIsValidatedBeforeReadingAndHelpListsIt() {
        for (String value : List.of("39", "241", "-40", "100.0", "wide")) {
            Run result = run("format", "--max-line-width", value, "missing.ili");
            assertEquals(CliTermination.USAGE_ERROR, result.result().termination());
            assertTrue(result.out().isEmpty());
        }
        assertEquals(CliTermination.USAGE_ERROR,
                run("format", "--max-line-width").result().termination());
        assertEquals(CliTermination.USAGE_ERROR,
                run("format", "--max-line-width", "40", "--max-line-width", "240", "missing.ili")
                        .result().termination());
        assertTrue(run("help").out().contains("--max-line-width"));
    }

    @Test
    void formatWritePreservesOriginalBytesOnBomOrInvalidUtf8() throws Exception {
        Path file = tempDir.resolve("Modell 🦊.ili");
        for (byte[] bytes : List.of(
                ("\ufeffINTERLIS 2.4; MODEL M AT \"x\" VERSION \"1\" = END M.")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                new byte[]{(byte) 0xff, (byte) 0xfe})) {
            Files.write(file, bytes);
            Run result = run("format", "--write", file.toString());
            assertEquals(1, result.result().exitCode(), result.err());
            assertTrue(result.out().isEmpty());
            org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, Files.readAllBytes(file));
        }
    }

    @Test
    void unsupportedGeneratorAndUnknownOptionsAreRejected() {
        Run generator = run("check", "--export", "XSD",
                TESTDATA.resolve("models/base24.ili").toString());
        assertEquals(2, generator.result().exitCode());
        assertEquals(CliTermination.USAGE_ERROR, generator.result().termination());
        assertTrue(generator.err().contains("unsupported option"));

        Run diagram = run("diagram", "--json",
                TESTDATA.resolve("models/base24.ili").toString());
        assertEquals(2, diagram.result().exitCode());

        Run format = run("format", "--unknown",
                TESTDATA.resolve("models/base24.ili").toString());
        assertEquals(2, format.result().exitCode());
    }

    @Test
    void formatDoesNotWriteInvalidSource() throws Exception {
        Path file = tempDir.resolve("broken.ili");
        String input = "INTERLIS 2.4;\nMODEL M AT \"x\" VERSION \"1\" =\n";
        Files.writeString(file, input);
        Run check = run("format", "--write", file.toString());
        assertEquals(1, check.result().exitCode());
        assertEquals(input, Files.readString(file));
    }

    @Test
    void jsonOutputIsMachineReadable() {
        Run run = run("check", "--json", TESTDATA.resolve("models/broken24.ili").toString());
        assertEquals(1, run.result().exitCode());
        assertTrue(run.out().startsWith("{"));
        assertTrue(run.out().contains("\"diagnostics\":["));
    }

    @Test
    void brokenOutputNeverReportsSuccess() {
        var broken = new PrintStream(new java.io.OutputStream() {
            @Override public void write(int value) throws java.io.IOException {
                throw new java.io.IOException("injected output failure");
            }
        });
        var environment = new CliEnvironment(Path.of("").toAbsolutePath(),
                new ByteArrayInputStream(new byte[0]), broken,
                new PrintStream(new ByteArrayOutputStream()), Map.of());
        assertEquals(CliTermination.OPERATIONAL_FAILURE,
                new DefaultCompilerCli().run(java.util.List.of("version"), environment,
                        CancellationToken.none()).termination());
    }

    private static Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        CliEnvironment environment = new CliEnvironment(Path.of("").toAbsolutePath(),
                new ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), Map.of());
        CliExecutionResult result = new DefaultCompilerCli().run(java.util.List.of(args), environment,
                CancellationToken.none());
        return new Run(result, out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }

    private record Run(CliExecutionResult result, String out, String err) {
    }
}
