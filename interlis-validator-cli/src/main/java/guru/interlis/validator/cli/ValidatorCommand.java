package guru.interlis.validator.cli;

import guru.interlis.execution.CancellationReason;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.repository.header.XtfHeaderProbe;
import guru.interlis.source.SourceId;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferPlanner;
import guru.interlis.transfer.TransferPlanningResult;
import guru.interlis.validation.*;
import guru.interlis.validation.host.*;
import guru.interlis.validation.jts.JtsGeometryEngine;
import guru.interlis.validation.mvstore.FilePoolValidationStorage;
import guru.interlis.validation.mvstore.MvStoreOptions;
import guru.interlis.validation.mvstore.MvStoreValidationStorage;
import guru.interlis.xtf23.Xtf23Exception;
import guru.interlis.xtf23.Xtf23Reader;
import guru.interlis.xtf24.Xtf24Exception;
import guru.interlis.xtf24.Xtf24Reader;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;


final class ValidatorCommand {

    private ValidatorCommand() { }

    static int run(List<String> args, Path cwd, PrintWriter out, PrintWriter err, CancellationToken token) {
        boolean json = args.stream().takeWhile(arg -> !arg.equals("--")).anyMatch("--json"::equals);
        var output = new ValidationOutput(json, out, err);
        ValidatorOptions options;
        try {
            options = ValidatorOptions.parse(args);
        } catch (IllegalArgumentException invalid) {
            if (!json) err.print(ValidatorOptions.usage());
            return output.failure(2, "options", List.of(invalid.getMessage()));
        }
        if (options.has("--help")) {
            err.print(ValidatorOptions.usage());
            return output.flush(0);
        }
        if (options.has("--version")) return output.version();
        output.maxDiagnostics = options.maxDiagnostics();
        output.scope = options.has("--partial") ? DatasetScope.PARTIAL_DATASET : DatasetScope.SUPPLIED_DATASET;
        if (options.log().isEmpty() && options.xtfLog().isEmpty()) return invoke(options, cwd, output, err, token);
        try (var logs = new ValidationLogs()) {
            logs.open(options, cwd, output.scope);
            output.logs = logs;
            return invoke(options, cwd, output, err, token);
        } catch (ValidationLogs.WriteFailure | IOException failure) {
            output.logs = null;
            return output.failure(3, "output", List.of(failure.getMessage()));
        }
    }

    private static int invoke(ValidatorOptions options, Path cwd, ValidationOutput output, PrintWriter err,
                              CancellationToken token) {
        try {
            return execute(options, cwd, output, err, token);
        } catch (Failure failure) {
            return output.failure(failure.code, failure.phase, failure.messages);
        } catch (OperationCancelledException cancelled) {
            int code = cancelled.reason() == CancellationReason.RESOURCE_LIMIT ? 3 : 4;
            return output.failure(code, output.phase, List.of(cancelled.reason().name()));
        } catch (XtfHeaderProbe.InvalidHeader invalid) {
            return output.failure(1, "header", List.of(invalid.getMessage()), "INVALID_WIRE");
        } catch (ActiveCoverage.PrimaryModelMismatch mismatch) {
            return output.failure(mismatch.getSuppressed().length == 0 ? 1 : 3,
                    "transfer", List.of(mismatch.getMessage()), "PRIMARY_MODEL_MISMATCH");
        } catch (guru.interlis.csv.CsvException invalid) {
            int code = invalid.reason() == guru.interlis.csv.CsvException.Reason.CONFIGURATION ? 2 : 3;
            return output.failure(code, "CSV reference", List.of(invalid.getMessage()), invalid.reason().name(),
                    invalid.line(), invalid.column());
        } catch (Xtf23Exception invalid) {
            return wireFailure(invalid.reason().name(), invalid, invalid.line(), invalid.column(), output);
        } catch (Xtf24Exception invalid) {
            return wireFailure(invalid.reason().name(), invalid, invalid.line(), invalid.column(), output);
        } catch (ValidationLogs.WriteFailure failure) {
            throw failure;
        } catch (IllegalArgumentException invalid) {
            return output.failure(output.phase.equals("configuration") ? 2 : 3, output.phase, List.of(String.valueOf(invalid.getMessage())));
        } catch (IOException | RuntimeException | LinkageError | java.util.ServiceConfigurationError failure) {
            return output.failure(3, output.phase,
                    List.of(failure.getClass().getSimpleName() + ": " + failure.getMessage()));
        }
    }

    private static int execute(ValidatorOptions options, Path cwd, ValidationOutput output,
                               PrintWriter err, CancellationToken token)
            throws Failure, IOException, XtfHeaderProbe.InvalidHeader {
        output.phase = "configuration";
        token.throwIfCancellationRequested();
        var config = options.configuration().resolve(cwd, token);
        if (options.has("--online-refdata") && options.has("--offline"))
            throw new Failure(2, "options", "Incompatible --offline and --online-refdata");
        var csvNames = new LinkedHashSet<>(config.directSources());
        var refModels = new LinkedHashSet<>(config.values("refModels"));
        for (var name : csvNames) refModels.add(config.csvSource(name).model());
        output.validationScope = config.scope().orElse(null);
        if (output.logs != null) {
            config.files().forEach(output.logs::protect);
            config.index().sources().forEach(output.logs::protect);
        }
        var inputs = output.inputs;
        var paths = new HashSet<Path>();
        var mappingPaths = config.paths("refmapping");
        if (output.logs != null) mappingPaths.forEach(output.logs::protect);
        var mapping = mappingPaths.isEmpty() ? null : new ReferenceDataMapping.Reader(token).read(mappingPaths, token);
        output.phase = "input";
        List<Path> direct;
        try {
            direct = config.paths("refdata");
        } catch (IllegalArgumentException invalid) {
            throw new Failure(2, "configuration", invalid.getMessage());
        }
        if (output.logs != null) direct.forEach(output.logs::protect);
        probe(options.primary(), InputRole.PRIMARY, cwd, paths, output, token);
        var primaryNames = new LinkedHashSet<>(config.values("models"));
        if (primaryNames.isEmpty()) inputs.forEach(input -> primaryNames.addAll(input.header().models().keySet()));
        var filter = options.configuration().activateFor();
        if (!primaryNames.isEmpty() && !primaryNames.containsAll(filter))
            throw new Failure(2, "configuration", "Missing primary model for conditional validation: " + filter);
        var active = filter.isEmpty() ? List.copyOf(primaryNames) : filter;
        var checks = config.validationModels(active);
        if (options.has("--explain-config"))
            return output.explain(config, List.copyOf(primaryNames), active, checks, mappingPaths, direct, options.has("--online-refdata"));
        var configured = options.configured(config, checks);
        probe(direct, InputRole.REFERENCE, cwd, paths, output, token);
        if (options.has("--verbose")) {
            inputs.forEach(input -> err.println("Preparing " + input.path() + " as " + input.format()));
        }
        output.phase = "model resolution";
        var models = ModelPreparation.prepare(configured, inputs, cwd, token,
                output.logs == null ? ignored -> { } : output.logs::protect, List.copyOf(refModels));
        var schema = models.schema();
        output.graph = schema.semanticGraph();
        if (output.logs != null) output.logs.models(output.graph);
        output.phase = "transfer planning";
        var graph = schema.semanticGraph();
        boolean mapped = mapping != null || !config.csvSources().isEmpty();
        var dataRoots = !mapped ? schema.rootModels().stream().filter(ref -> models.transferModels().contains(
                graph.symbol(ref.symbol()).orElseThrow().name().value())).toList()
                : TransferModels.withReferences(schema, models.transferModels());
        var additional = schema.rootModels().stream().filter(ref -> checks.contains(
                graph.symbol(ref.symbol()).orElseThrow().name().value())).toList();
        var transfer = switch (additional.isEmpty() && !mapped ? TransferPlanner.plan(schema)
                : TransferPlanner.plan(schema, TransferPlanner.Names.ORIGINAL, dataRoots)) {
            case TransferPlanningResult.Ready ready -> ready.plan();
            case TransferPlanningResult.Unsupported unsupported ->
                    throw new Failure(5, output.phase, unsupported.issues().toString());
        };
        var primary = transfer.models().stream()
                .filter(model -> models.primaryModels().contains(model.name().declared().toString()))
                .map(model -> model.symbol()).toList();
        output.phase = "function binding";
        var bindings = FunctionPlugins.load(schema, options.plugins(), cwd,
                output.logs == null ? ignored -> { } : output.logs::protect).withGeometry(JtsGeometryEngine.standard());
        try {
            bindings = ModelParameters.bind(schema, bindings, options.parameters(), config.scope(),
                    options.configuration().scopeParameter());
        } catch (IllegalArgumentException invalid) {
            throw new Failure(2, "options", invalid.getMessage());
        }
        output.phase = "validation planning";
        var plan = switch (ValidationPlanner.plan(transfer, ValidationProfile.DATASET, bindings, primary, additional)) {
            case ValidationPlanningResult.Ready ready -> ready.plan();
            case ValidationPlanningResult.Rejected rejected ->
                    throw new Failure(5, output.phase, rejected.problems().toString());
        };
        output.phase = "configuration";
        output.messages = new ConstraintMessages(schema, plan, config);
        if (output.logs != null) output.logs.messages = output.messages;
        var local = new ValidationOptions(options.maxDiagnostics(), true, options.has("--strict-charset"));
        var dataset = new DatasetOptions(local, output.scope);
        var coverage = new ActiveCoverage(plan);
        ValidationReport report;
        output.phase = "storage";
        try (var storage = openStorage(options, cwd);
             var run = output.logs == null ? DatasetValidator.session(plan, dataset, storage)
                     : DatasetValidator.session(plan, dataset, storage, output.logs)) {
            boolean publish = mapping == null;
            try {
                output.phase = "transfer";
                int primaryCount = options.primary().size();
                for (var input : inputs.subList(0, primaryCount)) {
                    output.currentInput = input.path();
                    read(input, transfer, run, coverage, !configured.models().isEmpty(), token);
                }
                output.currentInput = null;
                if (mapping != null) {
                    selectReferences(config, mapping, transfer, coverage, cwd, paths, output, csvNames, token);
                    publish = true;
                }
                if (!config.csvSources().isEmpty() || !csvNames.isEmpty()) {
                    output.phase = "configuration";
                    for (var csv : config.csvSources().values())
                        if (csv.topic().filter(coverage.primaryTopics()::contains).isPresent()) csvNames.add(csv.name());
                    for (var name : csvNames) {
                        var csv = config.csvSource(name);
                        if (transfer.models().stream().noneMatch(m -> m.name().declared().last().equals(csv.model())))
                            throw new Failure(2, "reference selection", "Unexpected CSV model. Use --ref-model " + csv.model());
                        var file = csv.resolve(config.index(), transfer, Path.of(System.getProperty("user.home"),
                                ".interlis", "reference-data"), java.time.Clock.systemUTC(), options.has("--online-refdata"), token);
                        if (file.isEmpty()) {
                            output.unavailableSources.add(name);
                            continue;
                        }
                        var path = file.get().localPath();
                        if (!paths.add(path)) throw new Failure(2, "reference selection", "Repeated CSV file " + path);
                        var header = new XtfHeaderProbe.Header(false, java.util.Map.of(csv.model(), Optional.empty()));
                        var input = new ValidationInput(path, InputRole.REFERENCE, header, csv);
                        inputs.add(input);
                        if (output.logs != null) { output.logs.protect(path); output.logs.header(input); }
                    }
                }
                output.phase = "transfer";
                for (var input : inputs.subList(primaryCount, inputs.size())) {
                    output.currentInput = input.path();
                    read(input, transfer, run, coverage, false, token);
                }
                output.currentInput = null;
                output.phase = "validation";
                report = run.finish(token);
            } finally {
                if (publish) output.provisional = run.findings();
                else if (output.logs != null) output.logs.discardFindings(options, cwd, output.scope);
            }
            output.phase = "cleanup";
        }
        token.throwIfCancellationRequested();
        output.phase = "validation";
        return output.report(report, coverage.gaps(report.coverage(), output.scope), plan);
    }

    private static void selectReferences(EffectiveValidationConfiguration config, ReferenceDataMapping mapping,
                                         TransferPlan transfer, ActiveCoverage coverage, Path cwd, Set<Path> paths,
                                         ValidationOutput output, Set<String> csvNames, CancellationToken token)
            throws IOException, Failure, XtfHeaderProbe.InvalidHeader {
        output.phase = "configuration";
        var selection = ReferenceDataResolver.selectSources(mapping, config.index(), config.scope(),
                coverage.primaryTopics(), token);
        output.selection = selection.local();
        csvNames.addAll(selection.names());
        if (!selection.matched()) {
            throw new Failure(5, "reference selection", "No matching reference mapping for scope "
                    + config.scope().orElse("(unspecified)") + " and topics " + output.selection.topics());
        }
        var accepted = new HashSet<String>();
        transfer.models().forEach(model -> accepted.add(model.name().declared().toString()));
        for (var path : output.selection.files()) {
            if (paths.contains(path)) continue;
            if (output.logs != null) output.logs.protect(path);
            probe(List.of(path), InputRole.REFERENCE, cwd, paths, output, token);
            for (var name : output.inputs.getLast().header().models().keySet()) {
                if (output.inputs.getLast().header().xtf23() && !accepted.contains(name)) throw new Failure(2, "reference selection",
                        "Unexpected model " + name + " in " + path + ". Use --ref-model " + name);
            }
        }
    }

    private static void probe(List<Path> supplied, InputRole role, Path cwd, Set<Path> paths,
                              ValidationOutput output, CancellationToken token)
            throws Failure, IOException, XtfHeaderProbe.InvalidHeader {
        for (var file : supplied) {
            token.throwIfCancellationRequested();
            output.phase = "input";
            var path = cwd.resolve(file).normalize().toAbsolutePath();
            output.currentInput = path;
            if (!Files.isRegularFile(path)) throw new Failure(3, "input", "Not a regular file: " + path);
            if (!paths.add(path.toRealPath())) throw new Failure(2, "options", "Repeated input file: " + path);
            output.phase = "header";
            var input = new ValidationInput(path, role, XtfHeaderProbe.inspect(path, token));
            output.inputs.add(input);
            if (output.logs != null) output.logs.header(input);
            output.currentInput = null;
        }
    }

    private static ValidationStorage openStorage(ValidatorOptions options, Path cwd) {
        return switch (options.storage()) {
            case MEMORY -> new InMemoryValidationStorage();
            case MVSTORE -> MvStoreValidationStorage.open(options.tempDir().map(cwd::resolve)
                    .orElseGet(() -> Path.of(System.getProperty("java.io.tmpdir"))), MvStoreOptions.defaults());
            case FILE_POOL -> FilePoolValidationStorage.open(options.tempDir().map(cwd::resolve)
                    .orElseGet(() -> Path.of(System.getProperty("java.io.tmpdir"))));
        };
    }

    private static void read(ValidationInput input, TransferPlan transfer, DatasetValidationSession run,
                             ActiveCoverage coverage, boolean explicitPrimary,
                             CancellationToken token) throws IOException, Failure {
        var source = new SourceId(input.path().toUri().toString());
        try (var stream = Files.newInputStream(input.path());
             var reader = input.csv() != null
                     ? new guru.interlis.csv.CsvReader(transfer, stream, input.csv().options(), Optional.of(source))
                     : input.header().xtf23()
                     ? new Xtf23Reader(transfer, stream, Optional.of(source))
                     : new Xtf24Reader(transfer, stream, Optional.of(source))) {
            if (reader instanceof Xtf24Reader xtf && (explicitPrimary || input.role() == InputRole.REFERENCE)) {
                xtf.allowAdditionalHeaderModels();
            }
            coverage.observe(reader, input, explicitPrimary);
            try {
                run.readInput(new InputDescriptor(new InputId(source.value()), input.role()), reader, token);
            } catch (Xtf24Exception failure) {
                if (input.role() == InputRole.REFERENCE && failure.reason() == Xtf24Exception.Reason.CONFIGURATION
                        && reader instanceof Xtf24Reader xtf && xtf.missingBasketModel().isPresent()) {
                    throw new Failure(2, "reference selection", failure.getMessage() + " in " + input.path()
                            + ". Use --ref-model " + xtf.missingBasketModel().orElseThrow());
                }
                throw failure;
            }
        }
    }

    private static int wireFailure(String reason, RuntimeException failure, int line, int column,
                                   ValidationOutput output) {
        int code = failure.getSuppressed().length > 0 ? 3 : switch (reason) {
            case "MALFORMED_XML", "UNSAFE_XML", "INVALID_WIRE", "DUPLICATE_ID" -> 1;
            case "UNSUPPORTED" -> 5;
            default -> 3;
        };
        return output.failure(code, "transfer", List.of(failure.getMessage()), reason, line, column);
    }

    static final class Failure extends Exception {
        final int code;
        final String phase;
        final List<String> messages;

        Failure(int code, String phase, String message) {
            this(code, phase, List.of(message));
        }

        Failure(int code, String phase, List<String> messages) {
            this.code = code;
            this.phase = phase;
            this.messages = List.copyOf(messages);
        }
    }
}
