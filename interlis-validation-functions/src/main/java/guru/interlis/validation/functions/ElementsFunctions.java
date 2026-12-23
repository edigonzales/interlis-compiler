package guru.interlis.validation.functions;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.*;
import guru.interlis.model.query.TypeRelations;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static guru.interlis.model.TypeKind.*;
import static guru.interlis.transfer.TransferValue.Undefined.INSTANCE;

/** Elements_V1_0 defaults, BAG concatenation and structure projections. */
public final class ElementsFunctions implements ValidationFunctionProvider {
    private static final String MODEL = "Elements_V1_0";
    private static final String ORIGINAL = "20251015";
    private static final String PROJECTED = "20251015-projection.1";

    /** Creates a stateless provider. */
    public ElementsFunctions() {}

    @Override public void register(FunctionRegistry registry) {
        var version = registry.hasModel(MODEL, PROJECTED) ? PROJECTED : ORIGINAL;
        if (!registry.hasModel(MODEL, version)) return;
        registry.register(MODEL + ".valuesN", version, List.of(TEXT), COLLECTION,
                "guru.interlis.elements", "1", new Numbers(null));
        registry.register(MODEL + ".valuesOfPath", version, List.of(TEXT), COLLECTION,
                "guru.interlis.elements", "1", new Names(null));
        registry.register(MODEL + ".existsInList", version, List.of(TEXT, COLLECTION), BOOLEAN,
                "guru.interlis.elements", "1", ElementsFunctions::contains);
        registry.register(MODEL + ".existsInListN", version, List.of(NUMERIC, COLLECTION), BOOLEAN,
                "guru.interlis.elements", "1", ElementsFunctions::contains);
        registry.register(MODEL + ".coalesceN", version, List.of(NUMERIC, NUMERIC), NUMERIC,
                "guru.interlis.elements", "1", (args, context, token) ->
                        args.getFirst() == INSTANCE ? args.getLast() : args.getFirst());
        registry.register(MODEL + ".concat", version, List.of(COLLECTION, COLLECTION), COLLECTION,
                "guru.interlis.elements", "1", new Concat());
        registry.register(MODEL + ".valuesOfPathAnyStructure", version, List.of(COLLECTION, TEXT), COLLECTION,
                "guru.interlis.elements", "1", new Projection(null, null));
    }

    private static TransferValue contains(List<TransferValue> args, FunctionContext context, CancellationToken token) {
        var value = args.getFirst();
        if (value == INSTANCE) return INSTANCE;
        if (args.getLast() instanceof TransferValue.Repeated items) {
            for (var item : items.values()) {
                context.checkpoint();
                if (value instanceof TransferValue.NumberValue a && item instanceof TransferValue.NumberValue b
                        ? a.exactValue().compareTo(b.exactValue()) == 0 : value.equals(item))
                    return new TransferValue.BooleanValue(true);
            }
        }
        return new TransferValue.BooleanValue(false);
    }

    private record Numbers(TransferValue constant) implements ValidationFunction {
        @Override public ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
            var arg = schema.semanticGraph().expression(call.children().getFirst()).orElseThrow();
            if (arg instanceof LiteralExpression literal && literal.textValue().isPresent())
                return new Numbers(parse(literal.textValue().get(), CancellationToken.none()));
            return this;
        }

        private static TransferValue parse(String source, CancellationToken token) {
            var items = new ArrayList<TransferValue>();
            try {
                for (String text : source.split(";", -1)) {
                    token.throwIfCancellationRequested();
                    var number = new java.math.BigDecimal(text.strip());
                    items.add(new TransferValue.NumberValue(number.toString(), number));
                }
            } catch (NumberFormatException invalid) {
                return INSTANCE;
            }
            return new TransferValue.Repeated(CollectionKind.LIST, items);
        }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (constant != null) return constant;
            return args.getFirst() instanceof TransferValue.Text text ? parse(text.value(), token) : INSTANCE;
        }
    }

    private record Names(FunctionPath path) implements ValidationFunction {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean requiresRelations() { return path == null || path.requiresRelations(); }
        @Override public boolean dependsOnCurrentRow() { return true; }
        @Override public ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
            return new Names(ValuePaths.literal(schema, call));
        }
        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (args.getFirst() == INSTANCE) return INSTANCE;
            if (path == null) return context.unsupported();
            var values = new ArrayList<TransferValue>();
            context.forEachValue(path, item -> {
                if (item instanceof TransferValue.Text) values.add(item);
                else if (item != INSTANCE) context.unsupported();
            });
            return values.isEmpty() ? INSTANCE : new TransferValue.Repeated(CollectionKind.BAG, values);
        }
    }

    private static final class Concat implements ValidationFunction {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean deterministic() { return true; }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (args.getFirst() == INSTANCE) return args.getLast();
            if (args.getLast() == INSTANCE) return args.getFirst();
            var left = ((TransferValue.Repeated) args.getFirst()).values();
            var right = ((TransferValue.Repeated) args.getLast()).values();
            if (left.isEmpty()) return args.getLast();
            if (right.isEmpty()) return args.getFirst();
            var result = new ArrayList<TransferValue>(Math.addExact(left.size(), right.size()));
            result.addAll(left);
            result.addAll(right);
            return new TransferValue.Repeated(CollectionKind.BAG, result);
        }
    }

    private record Wrapper(SymbolRef type, SymbolRef field, int dimensions) {
        static Wrapper bind(CompiledSchema schema, FunctionCallExpression call) {
            var graph = schema.semanticGraph();
            var types = new TypeRelations(graph);
            java.util.function.Function<TypeId, TypeDescriptor> effective = id -> graph.type(types.resolveAliases(
                    new TypeRef(schema.snapshotId(), id)).known().orElseThrow().effectiveType()).orElseThrow();
            var collection = (CollectionType) effective.apply(call.typeId());
            if (!(effective.apply(collection.elementType()) instanceof StructureValueType structure)) {
                throw new IllegalArgumentException("Expected a structure collection");
            }
            if (structure.target().isEmpty()) return null;
            var target = structure.target().orElseThrow();
            var fields = graph.effectiveMembers(target);
            if (fields.size() != 1 || !(graph.symbol(fields.getFirst().declaredSymbol()).orElseThrow()
                    instanceof AttributeSymbol field) || !(effective.apply(field.declaredType()) instanceof CoordinateType coord)
                    || coord.multiCoordinate()) throw new IllegalArgumentException("Expected a single coordinate field");
            return new Wrapper(new SymbolRef(schema.snapshotId(), target),
                    new SymbolRef(schema.snapshotId(), field.id()), coord.dimensions());
        }
    }

    private record Projection(FunctionPath path, Wrapper wrapper) implements ValidationFunction {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean requiresRelations() { return path == null || path.requiresRelations(); }
        @Override public boolean deterministic() { return true; }

        @Override public ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
            return new Projection(ValuePaths.literal(schema, call), Wrapper.bind(schema, call));
        }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (args.getFirst() == INSTANCE || args.getLast() == INSTANCE) return INSTANCE;
            if (path == null) return context.unsupported();
            var rows = ((TransferValue.Repeated) args.getFirst()).values();
            var result = new ArrayList<TransferValue>(rows.size());
            java.util.function.Consumer<TransferValue> project = item -> {
                if (item == INSTANCE) return;
                if (wrapper == null && item instanceof TransferValue.Structured) result.add(item);
                else if (wrapper != null && item instanceof TransferGeometry.Coordinate point
                        && point.ordinates().size() == wrapper.dimensions()) {
                    result.add(new TransferValue.Structured(wrapper.type(), Map.of(wrapper.field(), point)));
                } else context.unsupported();
            };
            for (var item : rows) {
                if (!(item instanceof TransferValue.Structured row)) return context.unsupported();
                context.forEachValue(row, path, project);
            }
            return result.isEmpty() ? INSTANCE : new TransferValue.Repeated(CollectionKind.BAG, result);
        }
    }
}
