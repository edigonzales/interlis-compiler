import example.heights.HeightFunctions;
import com.sun.management.ThreadMXBean;
import guru.interlis.compiler.*;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.QualifiedName;
import guru.interlis.source.*;
import guru.interlis.syntax.*;
import guru.interlis.transfer.*;
import guru.interlis.validation.*;
import guru.interlis.xtf24.Xtf24Reader;

import java.io.ByteArrayInputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Compares validation plans on a shared transfer plan and XTF input. */
class ValidatorViewProbe {
    private static final int POINTS = 10_000;
    private static final CancellationToken TOKEN = CancellationToken.none();
    private static final ThreadMXBean ALLOCATION = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);

    private static class Storage implements ValidationStorage, ValidationObjectTable {
        final InMemoryValidationStorage delegate = new InMemoryValidationStorage();
        int scans, loads;

        public ValidationTable table(StorageArea area) { return delegate.table(area); }
        public void close() { delegate.close(); }
        public void checkpoint() { delegate.checkpoint(); }
        public StorageUsage usage() { return delegate.usage(); }
        public ValidationObjectTable objects() { return this; }
        public boolean putIfAbsent(byte[] key, byte[] header, Optional<byte[]> payload) {
            return delegate.objects().putIfAbsent(key, header, payload);
        }
        public Optional<byte[]> getHeader(byte[] key) { return delegate.objects().getHeader(key); }
        public Optional<byte[]> getPayload(byte[] key) {
            loads++;
            return delegate.objects().getPayload(key);
        }
        public EntryCursor scanHeaders(byte[] start, Optional<byte[]> end) {
            scans++;
            return delegate.objects().scanHeaders(start, end);
        }
    }

    private record Sample(long nanos, long allocated, long stored, int scans, int loads) { }

    private static Sample run(TransferPlan transfer, ValidationPlan plan, byte[] input, boolean views) {
        long bytes = ALLOCATION.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        try (var storage = new Storage();
             var session = DatasetValidator.session(plan, DatasetOptions.defaults(), storage);
             var reader = new Xtf24Reader(transfer, new ByteArrayInputStream(input))) {
            session.readInput(new InputDescriptor(new InputId("test"), InputRole.PRIMARY), reader, TOKEN);
            var report = session.finish(TOKEN);
            long nanos = System.nanoTime() - start;
            long allocated = ALLOCATION.getCurrentThreadAllocatedBytes() - bytes;
            var constraints = report.coverage().constraints();
            long expected = views ? POINTS : 0;
            long checked = 0;
            for (var entry : constraints) {
                if (entry.status() == ValidationCoverage.ConstraintStatus.CHECKED) {
                    checked += entry.occurrences();
                } else throw new AssertionError(entry);
            }
            if (report.detectedViolations() != 0 || report.inspectedObjects() != POINTS
                    || checked != expected) {
                throw new AssertionError(report.examples() + " " + constraints);
            }
            return new Sample(nanos, allocated, storage.usage().bytes(), storage.scans, storage.loads);
        }
    }

    public static void main(String[] args) throws Exception {
        if (ALLOCATION == null || !ALLOCATION.isThreadAllocatedMemorySupported()) {
            throw new UnsupportedOperationException("Requires JVM thread allocation counters");
        }
        ALLOCATION.setThreadAllocatedMemoryEnabled(true);
        if (args.length != 0) throw new IllegalArgumentException("Usage: ValidatorViewProbe");
        var dir = Path.of("examples/sdk/validation/functions");
        var sources = new LinkedHashMap<SourceId, SourceText>();
        for (var name : List.of("Points", "HeightFunctions_V1", "JavaHeightChecks", "DirectChecks")) {
            var id = new SourceId("memory:/" + name + ".ili");
            var file = name.equals("DirectChecks") ? "JavaHeightChecks" : name;
            var model = Files.readString(dir.resolve(file + ".ili")).replace("TEXT*20", "TEXT*512");
            if (name.equals("DirectChecks")) {
                model = model.replace("JavaHeightChecks", name)
                        .replace("HeightFunctions_V1.isValidHeight(height)", "height <> 0.00");
            }
            sources.put(id, new SourceText(id, new SourceRevision(1), model));
        }
        var schema = compile(sources, List.of("Points", "DirectChecks", "JavaHeightChecks"));
        var data = schema.queries().findQualifiedName(QualifiedName.of("Points"));
        var transfer = ((TransferPlanningResult.Ready) TransferPlanner.plan(schema, TransferPlanner.Names.ORIGINAL, data)).plan();
        var registry = new FunctionRegistry(schema);
        new HeightFunctions().register(registry);
        var names = List.of("baseline", "DirectChecks", "JavaHeightChecks");
        var plans = new ArrayList<ValidationPlan>();
        for (var name : names) {
            var checks = name.equals("baseline") ? List.<guru.interlis.model.SymbolRef>of()
                    : schema.queries().findQualifiedName(QualifiedName.of(name));
            var bindings = name.equals("JavaHeightChecks") ? registry.bindings() : RuntimeBindings.empty();
            var result = ValidationPlanner.plan(transfer, ValidationProfile.DATASET, bindings, data, checks);
            plans.add(((ValidationPlanningResult.Ready) result).plan());
        }
        var xml = new StringBuilder("""
                <i:transfer xmlns:i="http://www.interlis.ch/xtf/2.4/INTERLIS" xmlns="http://www.interlis.ch/xtf/2.4/Points">
                <i:headersection><i:models><i:model>Points</i:model></i:models><i:sender>probe</i:sender></i:headersection>
                <i:datasection><Survey i:bid="points">
                """);
        for (int i = 0; i < POINTS; i++) {
            xml.append("<Point i:tid='p").append(i).append("'><number>").append("x".repeat(256))
                    .append("</number><height>495.30</height></Point>");
        }
        var input = xml.append("</Survey></i:datasection></i:transfer>").toString().getBytes(StandardCharsets.UTF_8);
        measure(names, 3, 7, n -> run(transfer, plans.get(n), input, n != 0));
    }

    private static CompiledSchema compile(Map<SourceId, SourceText> sources, List<String> models) {
        var syntax = SyntaxServices.create();
        var uses = new ArrayList<ImportSite>();
        var locations = new HashMap<String, ModelLocation>();
        for (var source : sources.values()) {
            var parsed = syntax.parse(source, ParseOptions.defaults(ParseMode.EDITOR), TOKEN);
            for (var model : parsed.root().models()) {
                locations.put(model.name(), new ModelLocation(source.id(), source.revision(), model.name(),
                        Optional.of(model.modelVersion()), model.range().startOffset()));
                for (var use : model.imports()) {
                    if (!use.modelName().equals("INTERLIS")) {
                        uses.add(new ImportSite(use.range(), model.name(), use.modelName()));
                    }
                }
            }
        }
        var imports = uses.stream().map(use -> new ImportBinding(use,
                new ImportResolution.Resolved(locations.get(use.importedModel())))).toList();
        var roots = models.stream()
                .<ModelSelector>map(name -> new ModelSelector.ByName(name, Optional.empty(), Optional.empty())).toList();
        var inputs = SourceSet.of(sources, imports, List.of(), new ResolutionFingerprint("view-probe"));
        var request = new CompilationRequest(roots, inputs, CompilerOptions.defaults());
        var outcome = CompilerEngines.create().compile(request, TOKEN);
        if (!(outcome instanceof CompilationOutcome.Succeeded compiled)) {
            throw new IllegalArgumentException(outcome instanceof CompilationOutcome.Rejected rejected
                    ? rejected.analysis().diagnostics().toString() : outcome.toString());
        }
        return compiled.schema();
    }

    private static void measure(List<String> names, int warmup, int runs, java.util.function.IntFunction<Sample> run) {
        var samples = new Sample[names.size()][runs];
        for (int r = 0; r < warmup + runs; r++) {
            for (int j = 0; j < names.size(); j++) {
                int n = (r + j) % names.size();
                var sample = run.apply(n);
                if (r >= warmup) samples[n][r - warmup] = sample;
            }
        }
        for (int n = 0; n < names.size(); n++) {
            var times = Arrays.stream(samples[n]).mapToLong(Sample::nanos).sorted().toArray();
            var bytes = Arrays.stream(samples[n]).mapToLong(Sample::allocated).sorted().toArray();
            var sample = samples[n][0];
            System.out.printf(Locale.ROOT, "%s %.2f ms, %d bytes allocated, %d stored, %d scans, %d payload loads%n",
                    names.get(n), times[runs / 2] / 1e6, bytes[runs / 2], sample.stored(), sample.scans(), sample.loads());
        }
    }
}
