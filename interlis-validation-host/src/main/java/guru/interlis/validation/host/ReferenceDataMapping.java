package guru.interlis.validation.host;

import guru.interlis.compiler.*;
import guru.interlis.execution.CancellationToken;
import guru.interlis.source.*;
import guru.interlis.transfer.*;
import guru.interlis.validation.*;
import guru.interlis.xtf24.Xtf24Exception;
import guru.interlis.xtf24.Xtf24Reader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Index of strictly validated IliVRefData_V1_0 transfers. A missing scope or topic is a wildcard. */
public final class ReferenceDataMapping {
    private record Key(String scope, String topic) { }
    private final Map<Key,List<String>> byKey = new LinkedHashMap<>();
    private final List<Path> sources;

    private ReferenceDataMapping(List<Path> sources) { this.sources = List.copyOf(sources); }

    public List<Path> sources() { return sources; }

    /** Compiles the bundled mapping schema separately from the caller's data schema. Reuse across runs. */
    public static final class Reader {
        private final TransferPlan transfer;
        private final ValidationPlan plan;

        public Reader(CancellationToken token) throws IOException {
            String name = "IliVRefData_V1_0";
            var id = new SourceId("resource:/" + name + ".ili");
            SourceText source;
            try (var in = Objects.requireNonNull(Reader.class.getResourceAsStream(name + ".ili"))) {
                source = new SourceText(id, new SourceRevision(1), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            var request = new CompilationRequest(List.of(new ModelSelector.ByName(name, Optional.empty(), Optional.empty())),
                    SourceSet.of(Map.of(id, source)), CompilerOptions.defaults());
            var outcome = CompilerEngines.create().compile(request, token);
            token.throwIfCancellationRequested();
            if (!(outcome instanceof CompilationOutcome.Succeeded compiled))
                throw new IllegalStateException("Cannot compile bundled mapping model: " + outcome);
            transfer = ((TransferPlanningResult.Ready) TransferPlanner.plan(compiled.schema())).plan();
            plan = ((ValidationPlanningResult.Ready) ValidationPlanner.plan(transfer, ValidationProfile.DATASET)).plan();
        }

        /** Reads each mapping once. Invalid files fail as configuration errors before any primary object is read. */
        public ReferenceDataMapping read(List<Path> sources, CancellationToken token) throws IOException {
            var result = new ReferenceDataMapping(sources);
            var graph = transfer.schema().semanticGraph();
            for (var file : sources) {
                token.throwIfCancellationRequested();
                if (Files.size(file) > 16L * 1024 * 1024) throw new IOException("Mapping exceeds 16 MiB: " + file);
                try (var stream = Files.newInputStream(file);
                     var reader = new Xtf24Reader(transfer, stream);
                     var storage = new InMemoryValidationStorage();
                     var session = DatasetValidator.session(plan, DatasetOptions.defaults(), storage)) {
                    reader.observeEvents((event, cancel) -> {
                        if (event instanceof TransferEvent.ObjectEvent object) {
                            var fields = new HashMap<String,TransferValue>();
                            object.object().data().values().forEach((ref, value) ->
                                    fields.put(graph.symbol(ref.symbol()).orElseThrow().name().value(), value));
                            result.add(file, fields);
                        }
                    });
                    session.readInput(new InputDescriptor(new InputId(file.toString()), InputRole.PRIMARY), reader, token);
                    var report = session.finish(token);
                    if (report.detectedViolations() != 0)
                        throw new IllegalArgumentException(file + ": " + report.examples().getFirst().code()
                                + " " + report.examples().getFirst().message());
                } catch (Xtf24Exception | ValidationStreamException invalid) {
                    throw new IllegalArgumentException(file + ": " + invalid.getMessage(), invalid);
                }
            }
            return result;
        }
    }

    private void add(Path file, Map<String,TransferValue> fields) {
        if (fields.get("ignore") instanceof TransferValue.BooleanValue b && b.value()) return;
        var key = new Key(text(fields.get("scope")), text(fields.get("topic")));
        if (!(fields.get("refdata") instanceof TransferValue.Repeated refs)) return;
        for (var ref : refs.values()) {
            if (ref instanceof TransferValue.Text value) {
                try {
                    byKey.computeIfAbsent(key, ignored -> new ArrayList<>())
                            .add(LocalSources.relativeTo(file.getParent(), value.value()));
                } catch (IllegalArgumentException invalid) {
                    throw new IllegalArgumentException(file + ": refdata " + invalid.getMessage(), invalid);
                }
            }
        }
    }

    private static String text(TransferValue field) {
        return field instanceof TransferValue.Text t ? t.value() : null;
    }

    List<String> matches(String scope, String topic) {
        return byKey.getOrDefault(new Key(scope, topic), List.of());
    }
}
