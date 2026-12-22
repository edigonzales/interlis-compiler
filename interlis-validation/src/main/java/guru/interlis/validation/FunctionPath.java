package guru.interlis.validation;

import guru.interlis.model.AssociationSymbol;
import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.CardinalityUpper;
import guru.interlis.model.ClassSymbol;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.RoleSymbol;
import guru.interlis.model.SemanticGraph;
import guru.interlis.model.SnapshotId;
import guru.interlis.model.StructureSymbol;
import guru.interlis.model.SymbolId;
import guru.interlis.model.ViewSymbol;
import guru.interlis.transfer.TransferValue;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Immutable, schema-bound attribute selection for external functions. The runtime source
 * class selects an already bound route. No transfer objects are retained by the plan.
 */
public final class FunctionPath {
    private record Hop(SymbolId association, SymbolId from, RoleSymbol to) {}
    private record Route(Hop hop, SymbolId field) {}
    private final SnapshotId snapshot;
    private final Map<SymbolId, Route> routes;
    private final boolean related;

    private FunctionPath(SnapshotId snapshot, Map<SymbolId, Route> routes, boolean related) {
        this.snapshot = snapshot;
        this.routes = Map.copyOf(routes);
        this.related = related;
    }

    /**
     * Binds an effective attribute or a binary association role followed by an attribute.
     * Pass non-null parsed names without the optional THIS prefix. A missing or ambiguous
     * route for the actual source class leaves evaluation unsupported.
     * @throws IllegalArgumentException for any other path length
     */
    public static FunctionPath bind(CompiledSchema schema, List<String> names) {
        names = List.copyOf(names);
        if (names.isEmpty() || names.size() > 2) throw new IllegalArgumentException("Expected [role,] attribute");
        var graph = schema.semanticGraph();
        var fields = new HashMap<SymbolId, SymbolId>();
        for (var symbol : graph.symbols()) {
            if (!(symbol instanceof ClassSymbol || symbol instanceof StructureSymbol)) continue;
            for (var member : graph.effectiveMembers(symbol.id())) {
                if (graph.symbol(member.declaredSymbol()).orElseThrow() instanceof AttributeSymbol field
                        && field.name().value().equals(names.getLast())) {
                    fields.put(symbol.id(), field.id());
                }
            }
        }
        var routes = new HashMap<SymbolId, Route>();
        if (names.size() == 1) {
            fields.forEach((type, field) -> routes.put(type, new Route(null, field)));
        } else {
            var ambiguous = new HashSet<SymbolId>();
            for (var symbol : graph.symbols()) {
                if (!(symbol instanceof AssociationSymbol association)) continue;
                var ends = graph.effectiveMembers(symbol.id()).stream()
                        .map(m -> graph.symbol(m.declaredSymbol()).orElseThrow())
                        .filter(RoleSymbol.class::isInstance).map(RoleSymbol.class::cast).toList();
                if (ends.size() != 2) continue;
                for (int i = 0; i < 2; i++) {
                    var to = ends.get(i);
                    if (!to.name().value().equals(names.getFirst())) continue;
                    var from = ends.get(1 - i);
                    var targets = to.targetRoots();
                    var field = targets.size() == 1 ? fields.get(targets.getFirst()) : null;
                    var hop = new Hop(association.id(), from.id(), to);
                    var roots = from.targetRoots();
                    for (var candidate : graph.symbols()) {
                        if (!(candidate instanceof ClassSymbol type) || !matches(graph, type, roots)) continue;
                        if (field == null || routes.put(type.id(), new Route(hop, field)) != null) {
                            ambiguous.add(type.id());
                        }
                    }
                }
            }
            ambiguous.forEach(routes::remove);
        }
        return new FunctionPath(schema.snapshotId(), routes, names.size() == 2);
    }

    private static boolean matches(SemanticGraph graph, ClassSymbol type, List<SymbolId> roots) {
        for (;;) {
            if (roots.contains(type.id())) return true;
            if (type.baseType().isEmpty()) return false;
            type = (ClassSymbol) graph.symbol(type.baseType().orElseThrow()).orElseThrow();
        }
    }

    /** Whether the selected path needs the dataset's association index. */
    public boolean requiresRelations() { return related; }

    void visit(EvaluationFrame frame, boolean current, boolean relations, Consumer<TransferValue> visitor) {
        if (!snapshot.equals(frame.plan().snapshotId())) throw new IllegalArgumentException("Unrelated path revision");
        if (related && !relations) throw new IllegalStateException("Role access not declared");
        if (current && frame.row().isPresent()) {
            var row = frame.row().orElseThrow();
            if (row.bases().size() != 1 || !(frame.plan().symbol(row.view()).orElseThrow()
                    instanceof ViewSymbol view)
                    || !(view.formation().orElse(null) instanceof ViewSymbol.Projection)) {
                throw new FunctionContext.Unavailable(EvaluationResult.Unsupported.INSTANCE);
            }
            frame = frame.forBase(row.bases().values().iterator().next());
        }
        if (!(frame.current() instanceof TransferValue.Structured row)) {
            throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.OBJECT_TYPE);
        }
        var route = routes.get(row.type().symbol());
        if (route == null) throw new FunctionContext.Unavailable(EvaluationResult.Unsupported.INSTANCE);
        if (frame.partial()) throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.POPULATION);
        if (!related) {
            visitor.accept(FunctionContext.readAttribute(frame, row, route.field()));
            return;
        }
        var context = frame.dataset().orElseThrow(() ->
                new FunctionContext.Unavailable(EvaluationResult.MissingContext.DATASET_REFERENCE));
        var data = context.dataset();
        var hop = route.hop();
        if (row != context.occurrence().data() || data.plan.transferPlan().object(data.plan.ref(hop.association())).isEmpty()) {
            throw new FunctionContext.Unavailable(EvaluationResult.Unsupported.INSTANCE);
        }
        if (!data.populationClosed(row.type())) {
            throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.POPULATION);
        }
        var result = data.relationTargets(context.occurrence(), hop.association(), hop.from(), hop.to().id());
        if (!(result instanceof EvaluationResult.KnownObjects objects)) throw new FunctionContext.Unavailable(result);
        if (objects.blocked().isPresent()) throw new FunctionContext.Unavailable(objects.blocked().orElseThrow());
        Consumer<ObjectHandle> read = handle -> {
            data.visit();
            var target = data.occurrence(handle);
            if (target.partial()) throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.POPULATION);
            visitor.accept(FunctionContext.readAttribute(data.frame(target), target.data(), route.field()));
        };
        var cardinality = hop.to().cardinality();
        if (!hop.to().ordered() && cardinality.lower().signum() == 0
                && cardinality.upper() instanceof CardinalityUpper.Unbounded) {
            new RelationPaths(data.temporary).visitUnordered(context.occurrence().handle(), hop.from(), hop.to().id(), read);
            return;
        }
        var handles = objects.all().get();
        var count = BigInteger.valueOf(handles.size());
        if (cardinality.lower().compareTo(count) > 0 || cardinality.upper() instanceof CardinalityUpper.Finite max
                && max.value().compareTo(count) < 0) {
            throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.DATASET_REFERENCE);
        }
        handles.forEach(read);
    }
}
