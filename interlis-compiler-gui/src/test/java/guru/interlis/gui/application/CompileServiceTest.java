package guru.interlis.gui.application;

import guru.interlis.compiler.CompilationOutcome;
import guru.interlis.compiler.RejectionReason;
import guru.interlis.compiler.WarningPolicy;
import guru.interlis.diagnostics.Phase;
import guru.interlis.diagnostics.Severity;
import guru.interlis.execution.CancellationReason;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.RunContextFactory;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.RepositoryBase;
import guru.interlis.repository.RepositoryCacheConfiguration;
import guru.interlis.repository.RepositorySource;
import guru.interlis.repository.SourceLocator;
import guru.interlis.source.SourceId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompileServiceTest {
    @TempDir
    Path directory;
    private final CompileService service = new CompileService();
    private final RunContextFactory contexts = RunContextFactory.defaults();

    @Test
    void allModelsOfEveryInputAreCheckedAndRetainTheRunSources() throws Exception {
        Path shared = write("shared models.ili", "INTERLIS 2.4; " + model("First", "") + model("Second", ""));
        Path unrelated = write("bad.ili", "INTERLIS 2.4; " + model("Unrelated", "CLASS C = value : UnknownType; END C;"));
        var inspected = service.inspect(shared, directory, CancellationToken.none()).orElseThrow();
        var defaults = SessionOptions.defaults();

        var allValid = compile(List.of(shared), defaults);
        var good = assertInstanceOf(CompilationOutcome.Succeeded.class, compiled(allValid));
        assertEquals(2, good.schema().rootModels().size());
        assertTrue(allValid.preparedClosure().orElseThrow().complete());

        var all = compile(List.of(shared, unrelated), defaults);
        assertTrue(rejection(all).reasons().contains(RejectionReason.SOURCE_ERRORS));
        assertTrue(all.diagnostics().stream().anyMatch(d -> d.severity() == Severity.ERROR && (d.phase() == Phase.TYPE_CHECKING || d.phase() == Phase.BINDING)));
        assertEquals(2, all.sources().size());
        SourceId id = inspected.source();
        var recorded = allValid.sources().get(id);
        Files.writeString(shared, "changed after the run");
        assertTrue(recorded.source().text().contains("MODEL Second"));
        assertEquals(recorded.source().revision(), good.analysis().sourceRevisions().get(id));
        assertTrue(recorded.digest().isPresent());
        assertThrows(UnsupportedOperationException.class, allValid.sources()::clear);
    }

    @Test
    void badFileHeaderAndMissingImportStayVisibleInTheirTypedOutcomes() throws Exception {
        Path invalid = write("header.ili", "THIS IS NOT AN INTERLIS HEADER");
        var inspected = service.inspect(invalid, directory, CancellationToken.none()).orElseThrow();
        var header = compile(List.of(invalid), SessionOptions.defaults());
        assertInstanceOf(CompilationOutcome.Rejected.class, compiled(header));
        assertTrue(header.diagnostics().stream().anyMatch(d -> d.primaryRange().map(range ->
                range.source().equals(inspected.source())).orElse(false)));

        Path missing = write("import.ili", "INTERLIS 2.4; " + model("Root", "IMPORTS Absent;"));
        var unresolved = compile(List.of(missing), offline());
        var failure = assertInstanceOf(CompileResult.RepositoryRejected.class, unresolved.outcome());
        assertEquals(guru.interlis.repository.SourceLoadException.Reason.OFFLINE,
                failure.rejection().problems().getFirst().loadReason().orElseThrow());
        assertTrue(failure.rejection().steps().stream().anyMatch(step ->
                step.repository().toString().startsWith("https://models.interlis.ch/")));
        assertFalse(unresolved.diagnostics().isEmpty());
        var noMatch = compile(List.of(missing), cachedEmptyIndex());
        assertTrue(rejection(noMatch).reasons().contains(RejectionReason.MISSING_INPUT));
        assertFalse(noMatch.diagnostics().isEmpty());
        assertFalse(noMatch.preparedClosure().orElseThrow().complete());
    }

    @Test
    void warningPolicyAndHostFailuresStayDistinct() throws Exception {
        Path warning = write("warnings.ili", "INTERLIS 2.4; " + model("Warn", "TOPIC T (ABSTRACT, ABSTRACT) = END T;"));
        var defaults = SessionOptions.defaults();
        var allowed = compile(List.of(warning), defaults);
        assertInstanceOf(CompilationOutcome.Succeeded.class, compiled(allowed));
        assertTrue(allowed.diagnostics().stream().anyMatch(diagnostic -> diagnostic.severity() == Severity.WARNING));
        assertTrue(rejection(compile(List.of(warning), defaults.withWarnings(WarningPolicy.REJECT_WARNINGS)))
                .reasons().contains(RejectionReason.WARNINGS_REJECTED));
        var unreadable = compile(List.of(warning, directory.resolve("does not exist.ili")), defaults);
        var failed = assertInstanceOf(CompileResult.InputFailed.class, unreadable.outcome());
        assertEquals(1, failed.problems().size());
        assertEquals(1, unreadable.sources().size());

        var cancelled = service.compile(request(List.of(warning), defaults),
                CancellationToken.requested(CancellationReason.USER_REQUESTED));
        assertEquals(new CompileResult.Cancelled(CancellationReason.USER_REQUESTED), cancelled.outcome());
    }

    @Test
    void existingHostResolverLoadsRepositoryClosureWithOriginalProvenance() throws Exception {
        Path repository = Files.createDirectory(directory.resolve("repo"));
        Files.writeString(repository.resolve("ilimodels.xml"), """
                <TRANSFER><ModelMetadata><Name>Dependency</Name><SchemaLanguage>ili2_4</SchemaLanguage>
                <File>Dependency.ili</File><Version>1</Version></ModelMetadata></TRANSFER>
                """);
        Path dependency = repository.resolve("Dependency.ili");
        Files.writeString(dependency, "INTERLIS 2.4; " + model("Dependency", "DOMAIN Kind = TEXT*20;"));
        Path root = write("root.ili", "INTERLIS 2.4; " + model("Root", "IMPORTS Dependency;"));
        var source = new RepositorySource(new RepositoryBase(repository.toUri()),
                new SourceLocator(repository.resolve("ilimodels.xml").toUri().toString()));
        var defaults = SessionOptions.defaults();
        var options = new SessionOptions(List.of(new ConfiguredRepository(source, true)), FetchPolicy.defaults(),
                RepositoryCacheConfiguration.disabled(), defaults.proxy(), defaults.warnings(), defaults.diagnosticLanguage());

        var result = compile(List.of(root), options);
        assertInstanceOf(CompilationOutcome.Succeeded.class, compiled(result));
        var captured = result.sources().get(new SourceId(dependency.toUri().toString()));
        assertEquals(CompileResult.Origin.REPOSITORY, captured.origin());
        assertTrue(captured.digest().isPresent());
        assertFalse(result.repositoryLock().orElseThrow().steps().isEmpty());
        assertTrue(result.repositoryLock().isPresent());

        Files.delete(dependency);
        var missing = compile(List.of(root), options);
        assertInstanceOf(CompileResult.RepositoryRejected.class, missing.outcome());
        assertFalse(((CompileResult.RepositoryRejected) missing.outcome()).rejection().steps().isEmpty());
    }

    @Test
    void neighbourSearchLoadsOnlyTheRequiredClosureAndSkipsOptionalMalformedUtf8() throws Exception {
        var root = write("Root.ili", "INTERLIS 2.4;" + model("Root", "IMPORTS Shared;"));
        var shared = write("other file.ili", "INTERLIS 2.4;" + model("Shared", "IMPORTS Leaf;"));
        write("more.ili", "INTERLIS 2.4;" + model("Leaf", ""));
        write("bad.ili", "INTERLIS 2.4;" + model("Invalid", "DOMAIN Invalid = Unknown;"));
        Files.write(directory.resolve("junk.ili"), new byte[]{(byte) 0xff});
        var result = compile(List.of(root), offline());
        var good = assertInstanceOf(CompilationOutcome.Succeeded.class, compiled(result));
        assertEquals(1, good.schema().rootModels().size());
        assertEquals(3, result.sources().size());
        var id = new SourceId(shared.toUri().toString());
        assertEquals(CompileResult.Origin.NEIGHBOUR, result.sources().get(id).origin());
        assertTrue(result.sources().get(id).digest().isPresent());
        assertEquals(guru.interlis.syntax.ParseMode.STRICT, result.syntax(id).orElseThrow().mode());
        assertTrue(result.repositoryLock().orElseThrow().steps().isEmpty());
        var explicit = compile(List.of(root, directory.resolve("junk.ili")), offline());
        assertEquals(guru.interlis.repository.SourceLoadException.Reason.INVALID_ENCODING,
                assertInstanceOf(CompileResult.InputFailed.class, explicit.outcome()).problems().getFirst().reason());
    }

    private SessionOptions offline() {
        var options = SessionOptions.defaults();
        var limits = options.fetchPolicy();
        return new SessionOptions(List.of(), new FetchPolicy(true, limits.maxBytes(), limits.connectTimeout(),
                limits.readTimeout(), limits.requestTimeout()), RepositoryCacheConfiguration.at(directory.resolve("cache")),
                options.proxy(), options.warnings(), options.diagnosticLanguage());
    }

    private SessionOptions cachedEmptyIndex() throws Exception {
        var cache = directory.resolve("cache");
        var key = "https/models.interlis.ch/ilimodels.xml";
        var bytes = "<TRANSFER><RepositoryIndex/></TRANSFER>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var digest = guru.interlis.repository.ContentDigest.sha256(bytes);
        var id = new SourceId("https://models.interlis.ch/ilimodels.xml");
        new guru.interlis.repository.DirectoryContentStore(cache).put(new guru.interlis.repository.VerifiedContent(id, digest, bytes));
        var url = Files.createDirectories(cache.resolve("by-url").resolve(key));
        Files.writeString(url.resolve(".current.xml"), """
                <interlis-cache version="3" source-key="%s" sha256="%s" downloaded-at="2026-01-01T00:00:00Z"/>
                """.formatted(key, digest.value()));
        return offline();
    }

    private CompileResult compile(List<Path> files, SessionOptions options) {
        return service.compile(request(files, options), CancellationToken.none());
    }

    private CompileRequest request(List<Path> files, SessionOptions options) {
        return new CompileRequest(contexts.createRoot(), 1, files, options, directory);
    }

    private static CompilationOutcome compiled(CompileResult result) {
        return assertInstanceOf(CompileResult.Compiled.class, result.outcome()).result();
    }

    private static guru.interlis.compiler.RejectionSummary rejection(CompileResult result) {
        return assertInstanceOf(CompilationOutcome.Rejected.class, compiled(result)).rejection();
    }

    private Path write(String name, String text) throws Exception {
        return Files.writeString(directory.resolve(name), text);
    }

    private static String model(String name, String body) {
        return " MODEL " + name + " AT \"https://example.invalid\" VERSION \"1\" = " + body + " END " + name + ". ";
    }
}
