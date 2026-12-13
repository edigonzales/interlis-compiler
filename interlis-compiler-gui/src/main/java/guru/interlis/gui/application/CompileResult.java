package guru.interlis.gui.application;

import guru.interlis.compiler.AnalysisSnapshot;
import guru.interlis.compiler.CompilationOutcome;
import guru.interlis.workspace.WorkspaceCapture;
import guru.interlis.workspace.resolution.PreparedClosure;
import guru.interlis.diagnostics.Diagnostic;
import guru.interlis.execution.CancellationReason;
import guru.interlis.repository.ContentDigest;
import guru.interlis.repository.RepositoryResolutionOutcome;
import guru.interlis.repository.ResolutionLock;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.SyntaxSnapshot;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A terminal result with the original source revisions and diagnostics for this request.
 * The capture, when present, is the strict preparation actually supplied to the compiler.
 * The actual compiler outcome supplies the gate decision and request diagnostics.
 */
public record CompileResult(CompileRequest request, Outcome outcome,
                            Map<SourceId, SourceSnapshot> sources, Optional<WorkspaceCapture> capture,
                            Optional<ResolutionLock> repositoryLock) {
    public CompileResult {
        Objects.requireNonNull(request);
        Objects.requireNonNull(outcome);
        sources = Map.copyOf(sources);
        Objects.requireNonNull(capture);
        Objects.requireNonNull(repositoryLock);
    }

    public Optional<PreparedClosure> preparedClosure() {
        return capture.map(WorkspaceCapture::resolution);
    }

    /** Syntax from the same run, including partial resolution failures. */
    public Optional<SyntaxSnapshot> syntax(SourceId id) {
        if (outcome instanceof RepositoryRejected rejected && rejected.syntax().containsKey(id)) {
            return Optional.of(rejected.syntax().get(id));
        }
        return capture.map(value -> value.reuse().previousSyntax().get(id));
    }

    public List<Diagnostic> diagnostics() {
        return switch (outcome) {
            case Compiled(var result) -> switch (result) {
                case CompilationOutcome.Succeeded(var schema, var analysis) -> analysis.requestDiagnostics();
                case CompilationOutcome.Rejected(var analysis, var rejection) -> analysis.requestDiagnostics();
                case CompilationOutcome.Cancelled(var analysis, var reason) ->
                        analysis.map(AnalysisSnapshot::requestDiagnostics).orElse(List.of());
                case CompilationOutcome.Failed(var failureId, var error) -> List.of(error);
            };
            case RepositoryRejected rejected -> rejected.rejection().diagnostics();
            default -> List.of();
        };
    }

    public enum Origin { LOCAL_INPUT, NEIGHBOUR, REPOSITORY }

    /** Original text and revision. A byte digest is present only when available from the loader. */
    public record SourceSnapshot(SourceText source, Optional<ContentDigest> digest, Origin origin) {
        public SourceSnapshot {
            Objects.requireNonNull(source);
            Objects.requireNonNull(digest);
            Objects.requireNonNull(origin);
        }
    }

    public sealed interface Outcome permits Compiled, RepositoryRejected, InputFailed, ResolutionStale, Cancelled, Failed {
    }

    public record Compiled(CompilationOutcome result) implements Outcome {
        public Compiled {
            Objects.requireNonNull(result);
        }
    }

    public record RepositoryRejected(RepositoryResolutionOutcome.Rejected rejection, Map<SourceId, SyntaxSnapshot> syntax) implements Outcome {
        public RepositoryRejected {
            Objects.requireNonNull(rejection);
            syntax = Map.copyOf(syntax);
        }
    }

    public record InputFailed(List<LocalInput.Problem> problems) implements Outcome {
        public InputFailed {
            problems = List.copyOf(problems);
        }
    }

    public record ResolutionStale() implements Outcome {
    }

    public record Cancelled(CancellationReason reason) implements Outcome {
        public Cancelled {
            Objects.requireNonNull(reason);
        }
    }

    public record Failed() implements Outcome {
    }
}
