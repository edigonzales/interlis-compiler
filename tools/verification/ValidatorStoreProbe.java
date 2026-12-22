package guru.interlis.validator.cli;

import com.sun.management.ThreadMXBean;
import guru.interlis.execution.CancellationToken;
import guru.interlis.source.SourceId;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferPlanner;
import guru.interlis.transfer.TransferPlanningResult;
import guru.interlis.validation.*;
import guru.interlis.validation.jts.JtsGeometryEngine;
import guru.interlis.validation.mvstore.FilePoolValidationStorage;
import guru.interlis.validation.mvstore.MvStoreOptions;
import guru.interlis.validation.mvstore.MvStoreValidationStorage;
import guru.interlis.xtf23.Xtf23Reader;
import guru.interlis.xtf24.Xtf24Reader;
import jdk.jfr.Recording;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToLongFunction;


/** Coverage and storage probes run outside the launcher timings, against its installed JARs. */
public final class ValidatorStoreProbe {
    private static final CancellationToken TOKEN = CancellationToken.none();
    private static volatile Object lastResult;

    private ValidatorStoreProbe() { }

    public static void main(String[] args) throws Exception {
        run("coverage", args, null);
    }

    /** Hooks for an untimed probe of one concrete storage layout. */
    public interface StorageObservation {
        default void phase(String name) throws Exception { }
        ValidationStorage wrap(ValidationStorage storage);
        void measure(String stage, Path temp) throws Exception;
        void inspect(ValidationPlan plan);
    }

    public static void run(String mode, String[] args, StorageObservation observation) throws Exception {
        if (args.length < 5 || !args[0].equals(mode)) {
            throw new IllegalArgumentException("Expected " + mode + " OBJECTS VIOLATIONS PROBE_TEMP LAUNCHER_ARGS...");
        }
        var expectedObjects = Long.parseLong(args[1]);
        var expectedViolations = Long.parseLong(args[2]);
        var temp = Path.of(args[3]).toAbsolutePath();
        int launcherStart = 4;
        String expectedUnchecked = null;
        if (args[launcherStart].equals("--expected-unchecked")) {
            if (args.length < 7) throw new IllegalArgumentException("Expected an unchecked rule and launcher arguments");
            expectedUnchecked = args[5];
            launcherStart = 6;
        }
        var cli = ValidatorOptions.parse(Arrays.asList(args).subList(launcherStart, args.length));
        if (!cli.has("--offline")) throw new IllegalArgumentException("Probes require the offline launcher option");
        Files.createDirectories(temp);
        try (var contents = Files.list(temp)) {
            if (contents.findAny().isPresent()) throw new IllegalArgumentException("Probe temp directory must be empty");
        }
        if (observation != null) observation.phase("start");
        var inputs = new ArrayList<ValidationInput>();
        addInputs(inputs, cli.primary(), InputRole.PRIMARY);
        var config = cli.configuration().resolve(Path.of("").toAbsolutePath(), TOKEN);
        addInputs(inputs, config.paths("refdata"), InputRole.REFERENCE);
        if (observation != null) observation.phase("headers");
        var prepared = compile(cli, inputs);
        if (observation != null) observation.phase("plan");
        var plan = prepared.validation();
        var transfer = prepared.transfer();
        var coverage = new ActiveCoverage(plan);
        var local = new ValidationOptions(cli.maxDiagnostics(), true);
        var dataset = new DatasetOptions(local,
                cli.has("--partial") ? DatasetScope.PARTIAL_DATASET : DatasetScope.SUPPLIED_DATASET);
        var backend = open(cli.storage(), temp);
        try (var storage = observation == null ? backend : observation.wrap(backend);
             var run = DatasetValidator.session(plan, dataset, storage)) {
            if (observation != null) observation.phase("session");
            for (var input : inputs) {
                var source = new SourceId(input.path().toUri().toString());
                try (var stream = Files.newInputStream(input.path());
                     var reader = input.header().xtf23()
                             ? new Xtf23Reader(transfer, stream, Optional.of(source))
                             : new Xtf24Reader(transfer, stream, Optional.of(source))) {
                    coverage.observe(reader, input, !cli.models().isEmpty());
                    run.readInput(new InputDescriptor(new InputId(source.value()), input.role()), reader, TOKEN);
                }
            }
            if (observation != null) observation.measure("ingest", temp);
            var report = observation == null ? run.finish(TOKEN) : finish(run);
            if (observation != null) observation.measure("finish", temp);
            var gaps = coverage.gaps(report.coverage(), dataset.scope());
            if (report.inspectedObjects() != expectedObjects || report.detectedViolations() != expectedViolations) {
                throw new IllegalStateException(report.toString());
            }
            if (expectedUnchecked != null ? !gaps.equals(List.of(expectedUnchecked))
                    : expectedViolations == 0 && dataset.scope() == DatasetScope.SUPPLIED_DATASET && !gaps.isEmpty()) {
                throw new IllegalStateException("Unexpected unchecked rules: " + gaps);
            }
            System.out.println("report\t" + report);
            System.out.println("unchecked\t" + gaps);
            if (observation != null) {
                observation.inspect(plan);
                observation.phase("report");
            }
        }
        if (observation != null) observation.phase("closed");
        try (var contents = Files.list(temp)) {
            if (contents.findAny().isPresent()) throw new IllegalStateException("Validation store cleanup failed");
        }
        if (observation != null) observation.phase("cleanup");
    }

    private static void addInputs(List<ValidationInput> inputs, List<Path> paths, InputRole role) throws Exception {
        for (var supplied : paths) {
            var path = supplied.toAbsolutePath().normalize();
            inputs.add(new ValidationInput(path, role, XtfHeaderProbe.inspect(path, TOKEN)));
        }
    }

    private static ValidationReport finish(DatasetValidationSession run) throws Exception {
        var trace = System.getProperty("validator.probe.trace");
        if (trace == null) return run.finish(TOKEN);
        var methods = System.getProperty("validator.probe.methods");
        if (methods == null || methods.isBlank()) throw new IllegalArgumentException("Missing JFR method filter");
        try (var recording = new Recording()) {
            recording.enable("jdk.MethodTrace").with("filter", methods).withoutThreshold().withStackTrace();
            recording.start();
            var report = run.finish(TOKEN);
            recording.stop();
            recording.dump(Path.of(trace));
            return report;
        }
    }

    private record PreparedPlans(TransferPlan transfer, ValidationPlan validation) { }

    private static PreparedPlans compile(ValidatorOptions options, List<ValidationInput> inputs)
            throws ValidatorCommand.Failure {
        var models = ModelPreparation.prepare(options, inputs, Path.of("").toAbsolutePath(), TOKEN);
        var transfer = ((TransferPlanningResult.Ready) TransferPlanner.plan(models.schema())).plan();
        var primary = transfer.models().stream()
                .filter(model -> models.primaryModels().contains(model.name().declared().toString()))
                .map(model -> model.symbol()).toList();
        var bindings = RuntimeBindings.empty().withGeometry(JtsGeometryEngine.standard());
        var validation = ((ValidationPlanningResult.Ready) ValidationPlanner.plan(transfer, ValidationProfile.DATASET,
                bindings, primary)).plan();
        return new PreparedPlans(transfer, validation);
    }

    private static ValidationStorage open(ValidatorOptions.Storage backend, Path temp) {
        return switch (backend) {
            case MEMORY -> new InMemoryValidationStorage();
            case MVSTORE -> MvStoreValidationStorage.open(temp, MvStoreOptions.defaults());
            case FILE_POOL -> FilePoolValidationStorage.open(temp);
        };
    }

    public static <K, T> void allocation(String label, List<K> handles, Function<K, T> read,
                                         ToLongFunction<T> consume) {
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        int warmup = 5_000;
        int measured = 10_000;
        consume(handles, read, consume, warmup);
        long before = bean.getCurrentThreadAllocatedBytes();
        long checksum = consume(handles, read, consume, measured);
        long allocated = bean.getCurrentThreadAllocatedBytes() - before;
        System.out.printf("allocation\t%s\t%d\t%d\t%d\t%d%n", label, warmup, measured, allocated, checksum);
    }

    private static <K, T> long consume(List<K> handles, Function<K, T> read,
                                    ToLongFunction<T> consume, int count) {
        long checksum = 0;
        for (int i = 0; i < count; i++) {
            var result = read.apply(handles.get(i % handles.size()));
            checksum += consume.applyAsLong(result);
            lastResult = result;
        }
        return checksum;
    }
}
