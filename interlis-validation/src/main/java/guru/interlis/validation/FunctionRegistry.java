package guru.interlis.validation;

import guru.interlis.model.CompiledSchema;
import guru.interlis.model.FunctionSymbol;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.Origin;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TypeId;
import guru.interlis.model.TypeKind;
import guru.interlis.model.TypeRef;
import guru.interlis.model.query.TypeRelations;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Mutable, single-threaded builder for a single schema revision. No process-wide registrations. */
public final class FunctionRegistry {
    private final CompiledSchema schema;
    private final TypeRelations types;
    private final Map<SymbolRef, FunctionBinding> functions = new LinkedHashMap<>();

    /** Creates an empty registry for the non-null, immutable schema. */
    public FunctionRegistry(CompiledSchema schema) {
        this.schema = Objects.requireNonNull(schema);
        types = new TypeRelations(schema.semanticGraph());
    }

    /** Whether this checked schema contains a model with the exact name and version. */
    public boolean hasModel(String name, String version) {
        var graph = schema.semanticGraph();
        return graph.qualifiedNames().getOrDefault(QualifiedName.of(name), List.of()).stream()
                .anyMatch(id -> graph.symbol(id).orElseThrow() instanceof ModelSymbol model
                        && model.modelVersion().equals(version));
    }

    /** Returns the checked schema for providers that need to inspect exact parameter restrictions. */
    public CompiledSchema schema() {
        return schema;
    }

    /**
     * Matches one external declaration by qualified name, exact MODEL VERSION and
     * alias-resolved parameter families in declaration order, including the result family.
     * The resulting binding retains the full declared signature.
     * @throws IllegalArgumentException if absent, ambiguous, incompatible or already bound
     */
    public void register(String name, String modelVersion, List<TypeKind> parameters, TypeKind result,
                         String implementationId, String implementationVersion, ValidationFunction implementation) {
        var graph = schema.semanticGraph();
        var qualified = new QualifiedName(List.of(name.split("\\.", -1)));
        var ids = graph.qualifiedNames().getOrDefault(qualified, List.of());
        if (ids.size() != 1 || !(graph.symbol(ids.getFirst()).orElseThrow() instanceof FunctionSymbol function)
                || function.origin() instanceof Origin.PredefinedOrigin) {
            throw new IllegalArgumentException("Expected one external function " + name);
        }
        var owner = function.owner().flatMap(graph::symbol).orElseThrow();
        while (!(owner instanceof ModelSymbol)) owner = owner.owner().flatMap(graph::symbol).orElseThrow();
        var model = (ModelSymbol) owner;
        if (!model.modelVersion().equals(modelVersion) || kind(function.returnType()) != result
                || !function.parameters().stream().map(p -> kind(p.typeId())).toList().equals(parameters)) {
            throw new IllegalArgumentException("Incompatible function signature or model version for " + name
                    + " in " + model.modelVersion());
        }
        var ref = new SymbolRef(schema.snapshotId(), function.id());
        var binding = new FunctionBinding(function, implementationId, implementationVersion, implementation);
        if (functions.putIfAbsent(ref, binding) != null) {
            throw new IllegalArgumentException("Duplicate implementation for " + name);
        }
    }

    private TypeKind kind(TypeId id) {
        var effective = types.resolveAliases(new TypeRef(schema.snapshotId(), id)).known().orElseThrow();
        return schema.semanticGraph().type(effective.effectiveType()).orElseThrow().kind();
    }

    /** Immutable snapshot of these functions. Further registrations do not affect this result. */
    public RuntimeBindings bindings() {
        return new RuntimeBindings(Map.of(), functions);
    }
}
