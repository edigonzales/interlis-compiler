package guru.interlis.gui.application;

import guru.interlis.compiler.CompilerEngine;
import guru.interlis.compiler.CompilerEngines;
import guru.interlis.compiler.CompilerOptions;
import guru.interlis.compiler.ModelSelector;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.repository.ContentDigest;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.FileSourceLoader;
import guru.interlis.repository.HostRepositories;
import guru.interlis.repository.LoadedSource;
import guru.interlis.repository.RepositoryProblem;
import guru.interlis.repository.RepositoryResolutionOutcome;
import guru.interlis.repository.RepositoryResolveOptions;
import guru.interlis.repository.RepositorySearchStep;
import guru.interlis.repository.ResolutionLock;
import guru.interlis.repository.SourceLoadException;
import guru.interlis.repository.SourceLocator;
import guru.interlis.repository.internal.LocalModelDiscovery;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.ParseMode;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.workspace.AnalysisRequest;
import guru.interlis.workspace.SourceChange;
import guru.interlis.workspace.SourceExpectation;
import guru.interlis.workspace.SourceUpdate;
import guru.interlis.workspace.UpdateRejectedException;
import guru.interlis.workspace.UpdateRejectionCode;
import guru.interlis.workspace.Workspace;
import guru.interlis.workspace.WorkspaceConfiguration;
import guru.interlis.workspace.Workspaces;
import guru.interlis.workspace.WorkspaceCapture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Synchronous background adapter. Each compile owns a fresh workspace and immutable result. */
public final class CompileService {

    public Optional<LocalInput> inspect(Path path, Path workingDirectory, CancellationToken token) {
        token.throwIfCancellationRequested();
        if (Files.isDirectory(path)) {
            return Optional.empty();
        }
        try {
            var source = readSource(path, workingDirectory, token);
            return Optional.of(new LocalInput(path, source.id(), Optional.empty()));
        } catch (SourceLoadException failure) {
            var id = new SourceId(workingDirectory.resolve(path).normalize().toUri().toString());
            return Optional.of(new LocalInput(path, id, Optional.of(problem(path, failure))));
        }
    }

    /** Loads a standalone preview. Its revision is local to this read, never a compiler revision. */
    public static SourceText readSource(Path path, Path directory, CancellationToken token) {
        var loaded = load(new FileSourceLoader(directory), path, token);
        int limit = ParseOptions.defaults(ParseMode.EDITOR).budget().maxSourceUtf16Length();
        if (loaded.text().length() > limit) {
            throw new SourceLoadException(SourceLoadException.Reason.TOO_LARGE,
                    "Source exceeds the limit of " + limit + " UTF-16 code units", null);
        }
        return new SourceText(loaded.sourceId(), new SourceRevision(1), loaded.text());
    }

    public CompileResult compile(CompileRequest request, CancellationToken token) {
        var state = new RunState(request);
        var defaults = WorkspaceConfiguration.defaults();
        var options = defaults.compilerOptions();
        var configuration = new WorkspaceConfiguration(new CompilerOptions(options.semanticProfile(),
                options.allowedLanguages(), request.options().warnings(), options.budget(), options.overlays()),
                defaults.resolutionPolicy(), defaults.resolverCatalog(), defaults.cacheLimits());
        var engine = CompilerEngines.create();
        try (Workspace workspace = Workspaces.create(engine, configuration)) {
            try {
                return state.complete(execute(engine, workspace, state, token));
            } catch (SourceLoadException failure) {
                Path path = failure.source().map(id -> Path.of(java.net.URI.create(id.value()))).orElse(request.workingDirectory());
                return state.complete(new CompileResult.InputFailed(List.of(problem(path, failure))));
            } catch (OperationCancelledException cancelled) {
                return state.complete(new CompileResult.Cancelled(cancelled.reason()));
            }
        }
    }

    private CompileResult.Outcome execute(CompilerEngine engine, Workspace workspace, RunState state, CancellationToken token) {
        var request = state.request;
        var loader = new FileSourceLoader(request.workingDirectory());
        var local = new LinkedHashSet<SourceId>();
        var problems = new ArrayList<LocalInput.Problem>();
        for (Path file : request.files()) {
            try {
                var loaded = load(loader, file, token);
                if (local.add(loaded.sourceId())) {
                    var digest = new ContentDigest("sha256", loaded.byteSha256());
                    add(workspace, loaded);
                    state.sources.put(loaded.sourceId(), new CompileResult.SourceSnapshot(
                            workspace.source(loaded.sourceId()).orElseThrow(), Optional.of(digest),
                            CompileResult.Origin.LOCAL_INPUT));
                }
            } catch (SourceLoadException failure) {
                problems.add(problem(file, failure));
            }
        }
        token.throwIfCancellationRequested();
        if (!problems.isEmpty()) {
            return new CompileResult.InputFailed(problems);
        }

        var roots = local.stream().<ModelSelector>map(ModelSelector.BySource::new).toList();
        var analysis = new AnalysisRequest(workspace.currentRevision(), roots);
        var capture = workspace.capture(analysis, ParseMode.STRICT, Map.of(), token);
        var options = request.options();
        boolean defaults = options.repositories().isEmpty();
        if (capture.resolution().pendingFetches().stream().anyMatch(fetch -> !fetch.modelName().isEmpty())) {
            var pins = new LinkedHashMap<SourceId, ContentDigest>();
            var candidates = defaults ? new LocalModelDiscovery(request.workingDirectory()).scan(local,
                    RepositoryResolveOptions.defaults(options.resolutionConfig()), pins,
                    workspace.configuration().compilerOptions().budget().maxSemanticWorkUnits(),
                    ignored -> {}, ignored -> {}, ignored -> {}, token)
                    : List.<guru.interlis.workspace.resolution.ModelHeader>of();
            var neighbours = java.util.Set.copyOf(pins.keySet());
            var resolveOptions = new RepositoryResolveOptions(options.resolutionConfig(), Map.of(), pins, Optional.empty());
            try (var host = HostRepositories.createObserved(request.workingDirectory(), options.cache(),
                    ignored -> {}, options.proxy())) {
                var resolution = host.closureService().resolveCaptured(workspace, capture, workspace.configuration(),
                        resolveOptions, candidates, ParseMode.STRICT, ignored -> {}, token);
                switch (resolution.outcome()) {
                    case RepositoryResolutionOutcome.Prepared(var update) -> {
                        token.throwIfCancellationRequested();
                        state.lock = Optional.of(update.lock());
                        update.apply(workspace);
                        update.lock().models().values().forEach(group ->
                                group.forEach(pin -> pins.putIfAbsent(pin.source(), pin.digest())));
                    }
                    case RepositoryResolutionOutcome.Rejected rejected -> {
                        rejected.sources().values().forEach(source -> state.remember(source, pins, neighbours));
                        // Like the CLI, preserve other diagnostics if ordinary lookup simply found no model.
                        if (!defaults || rejected.problems().getFirst().reason() != RepositoryProblem.Reason.NOT_FOUND
                                || rejected.steps().stream().anyMatch(step -> step.kind() == RepositorySearchStep.Kind.SELECTED)) {
                            state.capture = Optional.of(capture);
                            return new CompileResult.RepositoryRejected(rejected, resolution.syntax());
                        }
                        var available = rejected.sources().values().stream().filter(source -> !local.contains(source.id()))
                                .map(source -> new SourceUpdate(source.id(), new SourceExpectation.Absent(),
                                        new SourceChange.Replace(source.text()))).toList();
                        if (!available.isEmpty()) workspace.applyBatch(available, capture.workspaceRevision());
                    }
                    case RepositoryResolutionOutcome.Cancelled(var reason) -> { return new CompileResult.Cancelled(reason); }
                    case RepositoryResolutionOutcome.Stale ignored -> { return new CompileResult.ResolutionStale(); }
                }
                if (!capture.workspaceRevision().equals(workspace.currentRevision())) {
                    capture = workspace.capture(new AnalysisRequest(workspace.currentRevision(), roots),
                            ParseMode.STRICT, resolution.syntax(), token);
                    capture.request().sources().sources().values().forEach(source -> state.remember(source, pins, neighbours));
                }
            } catch (UpdateRejectedException conflict) {
                if (conflict.code() == UpdateRejectionCode.VERSION_CONFLICT) return new CompileResult.ResolutionStale();
                throw conflict;
            }
        }
        state.capture = Optional.of(capture);
        return new CompileResult.Compiled(engine.compile(capture.request(), capture.reuse(), request.context(), token));
    }

    private static LoadedSource load(FileSourceLoader loader, Path path, CancellationToken token) {
        token.throwIfCancellationRequested();
        if (Files.exists(path) && !Files.isRegularFile(path)) {
            throw new SourceLoadException(SourceLoadException.Reason.IO_FAILURE, "Input is not a regular file", null);
        }
        return loader.load(new SourceLocator(path.toString()), FetchPolicy.defaults(), token);
    }

    private static LocalInput.Problem problem(Path path, SourceLoadException failure) {
        return new LocalInput.Problem(path, failure.reason(), failure.getMessage());
    }

    private static void add(Workspace workspace, LoadedSource loaded) {
        try {
            workspace.update(new SourceUpdate(loaded.sourceId(), new SourceExpectation.Absent(), new SourceChange.Replace(loaded.text())));
        } catch (UpdateRejectedException rejected) {
            if (rejected.code() != UpdateRejectionCode.SOURCE_LIMIT_EXCEEDED) throw rejected;
            int limit = workspace.configuration().compilerOptions().budget().maxSourceUtf16Length();
            throw new SourceLoadException(SourceLoadException.Reason.TOO_LARGE,
                    "Source exceeds the limit of " + limit + " UTF-16 code units", rejected);
        }
    }

    private static final class RunState {
        private final CompileRequest request;
        private final Map<SourceId, CompileResult.SourceSnapshot> sources = new LinkedHashMap<>();
        private Optional<WorkspaceCapture> capture = Optional.empty();
        private Optional<ResolutionLock> lock = Optional.empty();

        private RunState(CompileRequest request) {
            this.request = request;
        }

        private void remember(SourceText source, Map<SourceId, ContentDigest> pins,
                              java.util.Set<SourceId> neighbours) {
            sources.computeIfAbsent(source.id(), id -> new CompileResult.SourceSnapshot(source,
                    Optional.ofNullable(pins.get(id)), neighbours.contains(id)
                            ? CompileResult.Origin.NEIGHBOUR : CompileResult.Origin.REPOSITORY));
        }

        private CompileResult complete(CompileResult.Outcome outcome) {
            return new CompileResult(request, outcome, sources, capture, lock);
        }
    }
}
