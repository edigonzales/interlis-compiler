package guru.interlis.cli;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RepositoryLogOrderTest {
    @TempDir Path directory;
    final DefaultRepositoryCacheTest fixture = new DefaultRepositoryCacheTest();
    @BeforeEach void setup() { fixture.directory = directory; }
    @AfterEach void stop() { fixture.stop(); }

    @Test void searchAndSelectionAreVisibleBeforeTheirHttpResponses() throws Exception {
        var stderr = new ByteArrayOutputStream();
        var beforeIndex = new AtomicReference<String>();
        var beforeModel = new AtomicReference<String>();
        String base = fixture.repository(path -> {
            if (path.equals("/ilimodels.xml")) beforeIndex.set(stderr.toString(StandardCharsets.UTF_8));
            if (path.equals("/Basis.ili")) beforeModel.set(stderr.toString(StandardCharsets.UTF_8));
        });
        fixture.success(fixture.run(stderr, "check", "Projekt.ili", "--repository", base, "--verbose"));
        assertTrue(beforeIndex.get().contains("Info: lookup    <Basis> in <" + base + ">"), beforeIndex.get());
        assertFalse(beforeIndex.get().contains("Info: download "), beforeIndex.get());
        assertTrue(beforeModel.get().contains("Info: selected  <Basis> (1)"), beforeModel.get());
        assertFalse(beforeModel.get().contains("Info: download  <" + base + "Basis.ili>"), beforeModel.get());
    }

    @Test void allCommandsStreamCurrentLookupSelectionAndVerificationInActualAccessOrder() throws Exception {
        String base = fixture.repository();
        for (String command : List.of("check", "compile", "analyze", "diagram")) {
            var run = fixture.run(command, "Projekt.ili", "--repository", base, "--verbose");
            fixture.success(run);
            var lines = run.err().lines().toList();
            var expected = new ArrayList<>(List.of("", "Info: lookup    <Basis> in <" + base + ">"));
            if (command.equals("check")) expected.add("Info: download  <" + base + "ilimodels.xml>");
            expected.add("Info: selected  <Basis> (1) from <" + base + "Basis.ili>");
            if (command.equals("check")) expected.add("Info: download  <" + base + "Basis.ili>");
            else expected.add("Info: cache hit <" + fixture.modelCacheFile(run) + ">");
            expected.add("");
            assertEquals(expected, lines.subList(1, lines.size() - 1), run.err());
            assertEquals(2, fixture.bodies.get(), "fresh application cache avoids all further transfers");
        }
    }

    @Test void lockHistoryIsNotReplayedOfflineAndFailuresRetainEarlierProgress() throws Exception {
        String base = fixture.repository();
        fixture.success(fixture.run("check", "Projekt.ili", "--repository", base, "--write-lock", "project.lock"));
        int requests = fixture.requests.get();
        for (boolean lock : List.of(false, true)) {
            var args = new ArrayList<>(List.of("check", "Projekt.ili", "--repository", base, "--offline", "--verbose"));
            if (lock) args.addAll(List.of("--read-lock", "project.lock"));
            var run = fixture.run(args.toArray(String[]::new)); fixture.success(run);
            assertFalse(run.err().contains("Info: download ") || run.err().contains("Loaded from"), run.err());
            if (lock) {
                var lines = run.err().lines().toList();
                assertEquals(List.of("", "Info: read lock <project.lock>",
                                "Info: cache hit <" + fixture.modelCacheFile(run) + ">", "      source:   <" + base + "Basis.ili>", ""),
                        lines.subList(1, lines.size() - 1), run.err());
                assertFalse(run.result().repositorySteps().isEmpty(), "Lock history remains available in the structured result");
            }
        }
        assertEquals(requests, fixture.requests.get());
        var missing = fixture.run("check", "--root", "Absent", "--repository", base, "--verbose");
        assertEquals(CliTermination.INPUT_UNRESOLVED, missing.result().termination());
        int search = missing.err().indexOf("Info: lookup    <Absent>");
        assertTrue(search >= 0 && search < missing.err().indexOf("Error: "), missing.err());
        Files.writeString(directory.resolve("Projekt.ili"), "INTERLIS 2.4; MODEL Projekt AT \"x\" VERSION \"1\" = IMPORTS Basis; CLASS C = value : Missing; END C; END Projekt.");
        var bad = fixture.run("check", "Projekt.ili", "--repository", base, "--verbose");
        assertEquals(CliTermination.SOURCE_REJECTED, bad.result().termination());
        assertTrue(bad.err().contains("Info: selected  <Basis> (1)"), bad.err());
        assertTrue(bad.err().contains("Error: "), bad.err());
    }
}
