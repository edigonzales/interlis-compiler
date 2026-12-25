package guru.interlis.validation.functions;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.BinaryOperator;
import guru.interlis.model.ClassSymbol;
import guru.interlis.model.CollectionKind;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TypeRef;
import guru.interlis.model.query.TypeRelations;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.BinaryExpressionSyntax;
import guru.interlis.syntax.EnumerationConstantExpressionSyntax;
import guru.interlis.syntax.ExpressionSyntax;
import guru.interlis.syntax.DefinedExpressionSyntax;
import guru.interlis.syntax.UnaryExpressionSyntax;
import guru.interlis.model.UnaryOperator;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.LiteralExpression;
import guru.interlis.syntax.FragmentKind;
import guru.interlis.syntax.ParenthesizedExpressionSyntax;
import guru.interlis.syntax.PathExpressionSyntax;
import guru.interlis.syntax.SyntaxServices;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.FunctionContext;
import guru.interlis.validation.FunctionRegistry;
import guru.interlis.validation.FunctionPath;
import guru.interlis.validation.ValidationFunction;
import guru.interlis.validation.ValidationFunctionProvider;

import java.util.ArrayList;
import java.util.function.Function;
import java.util.HashMap;
import java.util.List;

import static guru.interlis.model.TypeKind.*;

/** ObjectPool 2025-06-25 over supplied classes, enumeration predicates and single-valued roles. */
public final class ObjectPoolFunctions implements ValidationFunctionProvider {
    /** Creates a stateless provider. Registration is limited to the supported model version. */
    public ObjectPoolFunctions() { }

    private static final String MODEL = "ObjectPool_V1_0";
    private static final String VERSION = "2025-06-25";

    @Override public void register(FunctionRegistry registry) {
        if (!registry.hasModel(MODEL, VERSION)) return;
        var schema = registry.schema();
        registry.register(MODEL + ".allObjects", VERSION, List.of(CLASS_VALUE), COLLECTION,
                "guru.interlis.objectpool", "1", new Population(schema));
        registry.register(MODEL + ".filter", VERSION, List.of(COLLECTION, TEXT), COLLECTION,
                "guru.interlis.objectpool", "1", new Filter(schema, null));
    }

    private record Population(CompiledSchema schema) implements ValidationFunction.ClassPopulation {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean deterministic() { return true; }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (!(args.getFirst() instanceof TransferValue.ClassName name)) return TransferValue.Undefined.INSTANCE;
            var types = schema.queries().findQualifiedName(name.name());
            if (types.size() != 1 || !(schema.semanticGraph().symbol(types.getFirst().symbol()).orElseThrow()
                    instanceof ClassSymbol)) return context.unsupported();
            return context.population(types.getFirst());
        }
    }

    private record Filter(CompiledSchema schema, Condition prepared) implements ValidationFunction {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean deterministic() { return true; }
        @Override public boolean requiresRelations() { return prepared == null || prepared.roles(); }

        @Override public ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
            var text = schema.semanticGraph().expression(call.children().getLast()).orElseThrow();
            if (text instanceof LiteralExpression literal && literal.textValue().isPresent()) {
                var source = literal.textValue().orElseThrow();
                if (source.contains("{")) return correlated(schema, source);
                var condition = parse(source, CancellationToken.none());
                if (condition == null) return (args, context, token) -> context.unsupported();
                return new Filter(schema, condition);
            }
            return this;
        }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (!(args.getFirst() instanceof TransferValue.Repeated objects)
                    || !(args.getLast() instanceof TransferValue.Text filter)) return TransferValue.Undefined.INSTANCE;
            var condition = prepared != null ? prepared : parse(filter.value(), token);
            if (condition == null) return context.unsupported();
            var predicates = new HashMap<SymbolRef, Test>();
            var selected = new ArrayList<TransferValue>();
            for (var item : objects.values()) {
                context.checkpoint();
                if (!(item instanceof TransferValue.Structured row)) return context.unsupported();
                var predicate = predicates.computeIfAbsent(row.type(), type -> condition.bind(schema, context, type));
                if (predicate == null) return context.unsupported();
                if (predicate.apply(row) == Truth.TRUE) selected.add(row);
            }
            return new TransferValue.Repeated(CollectionKind.BAG, selected);
        }
    }

    // Accept direct equalities with an outer field in a conjunction. Never substitute data into code.
    private static ValidationFunction correlated(CompiledSchema schema, String source) {
        var terms = source.split("(?i)\\s+AND\\s+", -1);
        var equality = java.util.regex.Pattern.compile(
                "\\s*([A-Za-z][A-Za-z0-9_]*)\\s*==\\s*\\{([A-Za-z][A-Za-z0-9_]*)}\\s*");
        var fixed = new ArrayList<String>();
        var inner = new ArrayList<String>();
        var outer = new ArrayList<FunctionPath>();
        ValidationFunction unsupported = (args, context, token) -> context.unsupported();
        for (var term : terms) {
            var match = equality.matcher(term);
            if (!match.matches()) fixed.add(term);
            else {
                inner.add(match.group(1));
                outer.add(FunctionPath.bind(schema, List.of(match.group(2))));
            }
        }
        if (inner.isEmpty()) return unsupported;
        var condition = fixed.isEmpty() ? null : parse(String.join(" AND ", fixed), CancellationToken.none());
        if (!fixed.isEmpty() && condition == null) return unsupported;
        return new Lookup(schema, condition, List.copyOf(inner), List.copyOf(outer));
    }

    private record IndexKey(Condition condition, List<String> fields) {}
    private record Index(HashMap<Object, List<TransferValue>> rows, Class<?>[] types) {}
    private record Lookup(CompiledSchema schema, Condition condition, List<String> inner, List<FunctionPath> outer)
            implements ValidationFunction {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean dependsOnCurrentRow() { return true; }
        @Override public boolean requiresRelations() { return condition != null && condition.roles(); }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (!(args.getFirst() instanceof TransferValue.Repeated objects)) return TransferValue.Undefined.INSTANCE;
            var parts = new Object[inner.size()];
            for (int i = 0; i < parts.length; i++) {
                int part = i;
                context.forEachValue(outer.get(i), item -> parts[part] = key(item, context));
                if (parts[i] == null) return TransferValue.Undefined.INSTANCE;
            }
            var index = context.prepareArgument(0, new IndexKey(condition, inner), Index.class, () -> build(objects, context));
            for (int i = 0; i < parts.length; i++)
                if (index.types()[i] != null && index.types()[i] != parts[i].getClass()) return context.unsupported();
            var hits = index.rows().get(tuple(parts));
            return new TransferValue.Repeated(CollectionKind.BAG, hits == null ? List.of() : hits);
        }

        private Index build(TransferValue.Repeated objects, FunctionContext context) {
            var rows = HashMap.<Object, List<TransferValue>>newHashMap(objects.values().size());
            var types = new Class<?>[inner.size()];
            var predicates = new HashMap<SymbolRef, Test>();
            var fields = new HashMap<SymbolRef, SymbolRef[]>();
            for (var item : objects.values()) {
                context.checkpoint();
                if (!(item instanceof TransferValue.Structured row)) {
                    context.unsupported();
                    continue;
                }
                var slots = fields.computeIfAbsent(row.type(), type -> inner.stream().map(field -> {
                    var attr = attribute(schema, type, field);
                    if (attr == null) context.unsupported();
                    return new SymbolRef(schema.snapshotId(), attr.id());
                }).toArray(SymbolRef[]::new));
                if (condition != null) {
                    var test = predicates.computeIfAbsent(row.type(), type -> condition.bind(schema, context, type));
                    if (test == null) context.unsupported();
                    if (test.apply(row) != Truth.TRUE) continue;
                }
                var parts = new Object[slots.length];
                for (int i = 0; i < slots.length; i++) {
                    var value = key(context.attribute(row, slots[i]), context);
                    if (value == null) break;
                    if (types[i] != null && types[i] != value.getClass()) context.unsupported();
                    types[i] = value.getClass();
                    parts[i] = value;
                }
                if (parts[parts.length - 1] != null) {
                    var key = tuple(parts);
                    var hits = rows.putIfAbsent(key, List.of(row));
                    if (hits != null) {
                        if (hits.size() == 1) {
                            hits = new ArrayList<>(hits);
                            rows.put(key, hits);
                        }
                        hits.add(row);
                    }
                }
            }
            return new Index(rows, types);
        }

        private static Object tuple(Object[] parts) {
            return parts.length == 1 ? parts[0] : List.of(parts);
        }

        private static Object key(TransferValue value, FunctionContext context) {
            return switch (value) {
                case TransferValue.NumberValue n -> n.exactValue().stripTrailingZeros();
                case TransferValue.Text t -> t.value();
                case TransferValue.Undefined ignored -> null;
                default -> context.unsupported();
            };
        }
    }

    private enum Truth {
        TRUE, FALSE, UNDEFINED;
        Truth not() { return this == UNDEFINED ? this : this == TRUE ? FALSE : TRUE; }
    }
    private interface Test extends Function<TransferValue.Structured, Truth> { }
    private interface Condition {
        Test bind(CompiledSchema schema, FunctionContext context, SymbolRef type);
        default boolean roles() { return true; }
    }

    private record And(Condition left, Condition right) implements Condition {
        @Override public boolean roles() { return left.roles() || right.roles(); }
        @Override public Test bind(CompiledSchema schema, FunctionContext context, SymbolRef type) {
            var a = left.bind(schema, context, type);
            var b = right.bind(schema, context, type);
            if (a == null || b == null) return null;
            return row -> {
                var first = a.apply(row);
                if (first == Truth.FALSE) return Truth.FALSE;
                var second = b.apply(row);
                return first == Truth.UNDEFINED && second != Truth.FALSE ? Truth.UNDEFINED : second;
            };
        }
    }

    private record Not(Condition operand) implements Condition {
        @Override public boolean roles() { return operand.roles(); }
        @Override public Test bind(CompiledSchema schema, FunctionContext context, SymbolRef type) {
            var test = operand.bind(schema, context, type);
            return test == null ? null : row -> test.apply(row).not();
        }
    }

    private record Defined(List<String> path) implements Condition {
        @Override public Test bind(CompiledSchema schema, FunctionContext context, SymbolRef type) {
            if (path.size() == 1) {
                var field = attribute(schema, type, path.getFirst());
                if (field != null) {
                    var ref = new SymbolRef(schema.snapshotId(), field.id());
                    return row -> context.attribute(row, ref) == TransferValue.Undefined.INSTANCE ? Truth.FALSE : Truth.TRUE;
                }
            }
            var predicate = context.definedRoles(type, path);
            return row -> predicate.test(row) ? Truth.TRUE : Truth.FALSE;
        }
    }

    private record EnumerationTest(String name, List<String> value, boolean equal) implements Condition {
        @Override public boolean roles() { return false; }
        @Override public Test bind(CompiledSchema schema, FunctionContext context, SymbolRef type) {
            var field = attribute(schema, type, name);
            if (field == null) return null;
            var graph = schema.semanticGraph();
            var ref = new TypeRef(schema.snapshotId(), field.declaredType());
            var resolved = new TypeRelations(graph).resolveAliases(ref).known().orElseThrow();
            if (!(graph.type(resolved.effectiveType()).orElseThrow() instanceof EnumerationType enumeration)) return null;
            var literal = String.join(".", value);
            if (enumeration.values().stream().noneMatch(v -> v.path().equals(literal))) return null;
            var symbol = new SymbolRef(schema.snapshotId(), field.id());
            return row -> {
                var read = context.attribute(row, symbol);
                if (read == TransferValue.Undefined.INSTANCE) return Truth.UNDEFINED;
                if (!(read instanceof TransferValue.Enumeration actual)) {
                    context.unsupported();
                    return Truth.UNDEFINED;
                }
                return actual.path().equals(value) == equal ? Truth.TRUE : Truth.FALSE;
            };
        }
    }

    private record NumericTest(String name, java.math.BigDecimal expected) implements Condition {
        @Override public boolean roles() { return false; }
        @Override public Test bind(CompiledSchema schema, FunctionContext context, SymbolRef type) {
            var field = attribute(schema, type, name);
            if (field == null) return null;
            var graph = schema.semanticGraph();
            var ref = new TypeRef(schema.snapshotId(), field.declaredType());
            var resolved = new TypeRelations(graph).resolveAliases(ref).known().orElseThrow();
            if (graph.type(resolved.effectiveType()).orElseThrow().kind() != NUMERIC) return null;
            var symbol = new SymbolRef(schema.snapshotId(), field.id());
            return row -> {
                var value = context.attribute(row, symbol);
                if (value == TransferValue.Undefined.INSTANCE) return Truth.UNDEFINED;
                if (!(value instanceof TransferValue.NumberValue n)) {
                    context.unsupported();
                    return Truth.UNDEFINED;
                }
                return expected.compareTo(n.exactValue()) == 0 ? Truth.TRUE : Truth.FALSE;
            };
        }
    }

    private static AttributeSymbol attribute(CompiledSchema schema, SymbolRef type, String name) {
        var graph = schema.semanticGraph();
        for (var member : graph.effectiveMembers(type.symbol())) {
            if (graph.symbol(member.declaredSymbol()).orElseThrow() instanceof AttributeSymbol field
                    && field.name().value().equals(name) && !field.transientAttribute()) return field;
        }
        return null;
    }

    private static Condition parse(String expression, CancellationToken token) {
        var text = new SourceText(new SourceId("memory:/filter.ili"), new SourceRevision(1), expression);
        var parsed = SyntaxServices.create().parseFragment(text, text.range(0, expression.length()),
                FragmentKind.EXPRESSION, LanguageVersion.ILI24, token);
        if (!parsed.consumedEntireFragment() || !parsed.diagnostics().isEmpty()
                || !(parsed.root() instanceof ExpressionSyntax syntax)) return null;
        return condition(text, unwrap(syntax), 0);
    }

    private static Condition condition(SourceText text, ExpressionSyntax syntax, int depth) {
        if (depth > 128) return null;
        if (syntax instanceof UnaryExpressionSyntax unary && unary.operator() == UnaryOperator.NOT) {
            var inner = condition(text, unwrap(unary.operand()), depth + 1);
            return inner == null ? null : new Not(inner);
        }
        if (syntax instanceof DefinedExpressionSyntax defined) {
            var names = path(defined.operand());
            return names.isEmpty() ? null : new Defined(names);
        }
        if (!(syntax instanceof BinaryExpressionSyntax binary)) return null;
        if (binary.operator() == BinaryOperator.AND) {
            var a = condition(text, unwrap(binary.left()), depth + 1);
            var b = condition(text, unwrap(binary.right()), depth + 1);
            return a == null || b == null ? null : new And(a, b);
        }
        var names = path(binary.left());
        if (names.size() == 1 && binary.operator() == BinaryOperator.EQ
                && unwrap(binary.right()) instanceof guru.interlis.syntax.LiteralExpressionSyntax literal
                && literal.decimal().isPresent() && literal.unit().isEmpty())
            return new NumericTest(names.getFirst(), literal.decimal().get().exactValue());
        if (names.size() != 1 || binary.operator() != BinaryOperator.EQ && binary.operator() != BinaryOperator.NEQ
                || !(unwrap(binary.right()) instanceof EnumerationConstantExpressionSyntax constant)) return null;
        return new EnumerationTest(names.getFirst(), constant.segments().stream().map(text::slice).toList(),
                binary.operator() == BinaryOperator.EQ);
    }

    private static List<String> path(ExpressionSyntax syntax) {
        if (!(unwrap(syntax) instanceof PathExpressionSyntax path)) return List.of();
        var steps = path.segments();
        if (steps.isEmpty() || steps.stream().anyMatch(s -> s.associationAccess()
                || s.associationQualifier().isPresent() || s.index().isPresent())) return List.of();
        return steps.stream().skip(steps.getFirst().name().text().equals("THIS") ? 1 : 0)
                .map(step -> step.name().text()).toList();
    }

    private static ExpressionSyntax unwrap(ExpressionSyntax syntax) {
        while (syntax instanceof ParenthesizedExpressionSyntax group) syntax = group.inner();
        return syntax;
    }
}
