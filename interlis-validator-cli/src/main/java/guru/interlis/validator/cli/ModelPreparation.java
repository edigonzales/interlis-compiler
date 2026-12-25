package guru.interlis.validator.cli;

import guru.interlis.compiler.CompilationOutcome;
import guru.interlis.compiler.CompilerEngines;
import guru.interlis.compiler.ModelSelector;
import guru.interlis.compiler.RejectionReason;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.model.CompiledSchema;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.HostRepositories;
import guru.interlis.repository.ModelSourceLocations;
import guru.interlis.repository.RepositoryCacheConfiguration;
import guru.interlis.repository.RepositoryConfig;
import guru.interlis.repository.RepositoryProblem;
import guru.interlis.repository.RepositoryResolutionOutcome;
import guru.interlis.repository.RepositoryResolveOptions;
import guru.interlis.repository.RepositorySource;
import guru.interlis.validation.InputRole;
import guru.interlis.workspace.AnalysisRequest;
import guru.interlis.workspace.WorkspaceCompileRequest;
import guru.interlis.workspace.WorkspaceConfiguration;
import guru.interlis.workspace.Workspaces;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

final class ModelPreparation {
    private ModelPreparation() { }

    record Prepared(CompiledSchema schema, List<String> primaryModels, Set<String> transferModels) { }

    static Prepared prepare(ValidatorOptions options, List<ValidationInput> inputs, Path cwd,
                            CancellationToken token) throws ValidatorCommand.Failure {
        return prepare(options, inputs, cwd, token, ignored -> { }, List.of());
    }

    static Prepared prepare(ValidatorOptions options, List<ValidationInput> inputs, Path cwd,
                            CancellationToken token, Consumer<Path> protect, List<String> referenceModels) throws ValidatorCommand.Failure {
        var declarations = new LinkedHashMap<String, Optional<String>>();
        var primary = new LinkedHashSet<>(options.models());
        var directories = new LinkedHashSet<String>();
        for (var input : inputs) {
            token.throwIfCancellationRequested();
            directories.add(input.path().getParent().toString());
            for (var entry : input.header().models().entrySet()) {
                var previous = declarations.putIfAbsent(entry.getKey(), entry.getValue());
                if (previous != null && previous.isPresent() && entry.getValue().isPresent()
                        && !previous.equals(entry.getValue())) {
                    throw new ValidatorCommand.Failure(1, "header",
                            "Conflicting model versions for " + entry.getKey() + " at " + input.path());
                }
                if (previous != null && previous.isEmpty()) declarations.put(entry.getKey(), entry.getValue());
                if (options.models().isEmpty() && input.role() == InputRole.PRIMARY) primary.add(entry.getKey());
            }
        }
        var closureNames = new LinkedHashSet<>(primary);
        for (var input : inputs) {
            if (input.role() == InputRole.REFERENCE) closureNames.addAll(input.header().models().keySet());
        }
        closureNames.addAll(referenceModels);
        var transferModels = Set.copyOf(closureNames);
        closureNames.addAll(options.validationModels());
        List<ModelSelector> roots = closureNames.stream()
                .<ModelSelector>map(name -> new ModelSelector.ByName(name,
                        options.models().contains(name) ? Optional.empty() : declarations.getOrDefault(name, Optional.empty()),
                        Optional.empty()))
                .toList();
        directories.add(ModelSourceLocations.PUBLIC_REPOSITORY);
        var locations = options.repositories().isEmpty() ? List.copyOf(directories) : options.repositories();
        var policy = FetchPolicy.defaults();
        try (var workspace = Workspaces.create(CompilerEngines.create(), WorkspaceConfiguration.defaults());
             var access = HostRepositories.createObserved(cwd,
                     RepositoryCacheConfiguration.defaults(Path.of(System.getProperty("user.home"))), ignored -> { })) {
            var offline = new FetchPolicy(true, policy.maxBytes(), policy.connectTimeout(),
                    policy.readTimeout(), policy.requestTimeout());
            var loader = ModelSourceLocations.withLooseDirectories(
                    access.loader(), (options.has("--offline") || options.has("--offline-models")) ? offline : policy, protect);
            var repositories = configure(locations, cwd, token);
            var service = access.closureService(loader);
            var result = service.resolve(workspace, new AnalysisRequest(workspace.currentRevision(), roots),
                    RepositoryResolveOptions.defaults(new RepositoryConfig(repositories, policy)), token);
            switch (result) {
                case RepositoryResolutionOutcome.Prepared prepared -> prepared.update().apply(workspace);
                case RepositoryResolutionOutcome.Cancelled cancelled -> throw new OperationCancelledException(cancelled.reason());
                case RepositoryResolutionOutcome.Rejected rejected -> {
                    int code = rejected.problems().stream().allMatch(problem ->
                            problem.reason() == RepositoryProblem.Reason.INVALID_SOURCE) ? 1 : 3;
                    throw new ValidatorCommand.Failure(code, "model resolution",
                            rejected.problems().stream().map(p -> p.reason() + " " + p.modelName()).toList());
                }
                case RepositoryResolutionOutcome.Stale ignored ->
                        throw new ValidatorCommand.Failure(3, "model resolution", "Model sources changed during resolution");
            }
            return switch (workspace.compile(new WorkspaceCompileRequest(workspace.currentRevision(), roots), token)) {
                case CompilationOutcome.Succeeded compiled -> new Prepared(compiled.schema(), List.copyOf(primary), transferModels);
                case CompilationOutcome.Cancelled cancelled -> throw new OperationCancelledException(cancelled.reason());
                case CompilationOutcome.Failed failed -> throw new ValidatorCommand.Failure(3, "compilation",
                        failed.error().code().value() + " " + failed.failureId().value());
                case CompilationOutcome.Rejected rejected -> {
                    var reasons = rejected.rejection().reasons();
                    int code = reasons.contains(RejectionReason.SOURCE_ERRORS)
                            && !reasons.contains(RejectionReason.MISSING_INPUT)
                            && !reasons.contains(RejectionReason.ENVIRONMENT_FAILURE) ? 1 : 3;
                    var diagnosticIds = Set.copyOf(rejected.rejection().diagnosticIds());
                    throw new ValidatorCommand.Failure(code, "compilation",
                            rejected.analysis().diagnostics().stream()
                                    .filter(d -> diagnosticIds.contains(d.id()))
                                    .map(d -> d.code().value() + " " + d.messageKey() + " " + d.arguments()
                                            + d.primaryRange().map(r -> " at " + r.source().value() + ":" + r.startOffset()).orElse(""))
                                    .toList());
                }
            };
        }
    }

    private static List<RepositorySource> configure(List<String> locations, Path cwd, CancellationToken token)
            throws ValidatorCommand.Failure {
        var indexed = new ArrayList<RepositorySource>();
        for (var location : locations) {
            token.throwIfCancellationRequested();
            try {
                indexed.add(ModelSourceLocations.parse(location, cwd));
            } catch (IllegalArgumentException invalid) {
                throw new ValidatorCommand.Failure(2, "options", "Invalid repository location");
            }
        }
        return List.copyOf(indexed);
    }
}
