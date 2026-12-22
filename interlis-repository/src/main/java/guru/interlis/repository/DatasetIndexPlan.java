package guru.interlis.repository;

import guru.interlis.compiler.CompilationOutcome;
import guru.interlis.compiler.CompilationRequest;
import guru.interlis.compiler.CompilerEngines;
import guru.interlis.compiler.CompilerOptions;
import guru.interlis.compiler.ModelSelector;
import guru.interlis.compiler.SourceSet;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.SymbolRef;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferPlanner;
import guru.interlis.transfer.TransferPlanningResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Snapshot-bound slots shared by all local catalogues of one DatasetIdx16 edition. */
record DatasetIndexPlan(TransferPlan transfer, SymbolRef topic, SymbolRef dataset, SymbolRef id,
                        SymbolRef version, SymbolRef previous, SymbolRef baskets, SymbolRef files,
                        SymbolRef format, SymbolRef file, SymbolRef path) {
    private static final String MODEL = "DatasetIdx16";

    // Only these two bundled resources can enter the cache. Never cache a failed or cancelled build.
    private enum Edition {
        ORIGINAL("2018-11-21"), CORRECTED("2022-10-10");

        private final String version;
        private DatasetIndexPlan plan;

        Edition(String version) { this.version = version; }

        synchronized DatasetIndexPlan prepare(CancellationToken token) throws IOException {
            token.throwIfCancellationRequested();
            if (plan == null) plan = compile(version, token);
            return plan;
        }
    }

    static DatasetIndexPlan forVersion(String version, CancellationToken token) throws IOException {
        for (var edition : Edition.values()) {
            if (edition.version.equals(version)) return edition.prepare(token);
        }
        throw new IllegalArgumentException("Unsupported DatasetIdx16 version " + version);
    }

    private static DatasetIndexPlan compile(String version, CancellationToken token) throws IOException {
        String resource = version + "/" + MODEL + ".ili";
        var id = new SourceId("resource:/" + resource);
        SourceText source;
        try (var stream = DatasetIndexPlan.class.getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("Missing bundled " + resource);
            source = new SourceText(id, new SourceRevision(1), new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        var root = new ModelSelector.ByName(MODEL, Optional.of(version), Optional.empty());
        var request = new CompilationRequest(List.of(root), SourceSet.of(Map.of(id, source)), CompilerOptions.defaults());
        var result = CompilerEngines.create().compile(request, token);
        if (result instanceof CompilationOutcome.Cancelled cancelled)
            throw new OperationCancelledException(cancelled.reason());
        if (!(result instanceof CompilationOutcome.Succeeded compiled))
            throw new IllegalStateException("Cannot compile bundled " + resource + ": " + result);
        var planning = TransferPlanner.plan(compiled.schema());
        if (!(planning instanceof TransferPlanningResult.Ready ready))
            throw new IllegalStateException("Cannot plan bundled " + resource + ": " + planning);
        var plan = ready.plan();
        var topic = QualifiedName.of(MODEL, "DataIndex");
        var dataset = topic.child("DatasetMetadata");
        var metadata = QualifiedName.of(MODEL, "Metadata");
        var part = QualifiedName.of(MODEL, "DataFile");
        token.throwIfCancellationRequested();
        return new DatasetIndexPlan(plan, symbol(plan, topic), symbol(plan, dataset),
                symbol(plan, metadata.child("id")), symbol(plan, metadata.child("version")),
                symbol(plan, metadata.child("precursorVersion")), symbol(plan, dataset.child("baskets")),
                symbol(plan, dataset.child("files")), symbol(plan, part.child("fileFormat")),
                symbol(plan, part.child("file")), symbol(plan, QualifiedName.of(MODEL, "File", "path")));
    }

    private static SymbolRef symbol(TransferPlan plan, QualifiedName name) {
        var matches = plan.schema().queries().findQualifiedName(name);
        if (matches.size() != 1) throw new IllegalStateException("Expected one bundled declaration " + name);
        return matches.getFirst();
    }
}
