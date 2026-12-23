package guru.interlis.validation;

import guru.interlis.execution.OperationCancelledException;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.LiteralExpression;
import guru.interlis.model.LiteralKind;
import guru.interlis.model.SymbolValueExpression;
import guru.interlis.model.SymbolId;
import guru.interlis.model.FunctionSymbol;
import guru.interlis.model.PathExpression;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.model.TypeId;
import guru.interlis.model.internal.TypeCompatibility;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferValue;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static guru.interlis.validation.EvaluationResult.*;

final class FunctionInvoker {
    private final SymbolRef canonical;
    private final FunctionSymbol function;
    private final ValidationFunction implementation;
    private final TypeDescriptor[] formalTypes;
    private final TypeDescriptor resultType;
    private final boolean[] sequences;
    private final boolean dataset;

    private final Object[] argumentKeys;
    private final Object[] checkKeys;
    private final Object resultKey;
    private final SymbolRef[] streamed;

    record ConstantCall(SymbolId function, List<Object> arguments) { }
    private record Literal(LiteralKind kind, String spelling) { }
    private record InputCheck(Object key, TypeId target, boolean sequence, boolean mandatory) { }

    static FunctionInvoker bind(ValidationPlan plan, FunctionCallExpression call,
                                Map<ExpressionId, FunctionInvoker> bound, Map<ConstantCall, Object> constants) {
        var existing = bound.get(call.id());
        if (existing != null) return existing;
        var target = call.targetFunction().orElseThrow();
        var binding = plan.bindings().functions().get(plan.ref(plan.canonical(target)));
        if (binding == null) return null;
        var invoker = new FunctionInvoker(plan, call, binding, bound, constants);
        bound.put(call.id(), invoker);
        return invoker;
    }

    private FunctionInvoker(ValidationPlan plan, FunctionCallExpression call, FunctionBinding binding,
                            Map<ExpressionId, FunctionInvoker> bound, Map<ConstantCall, Object> constants) {
        var schema = plan.transferPlan().schema();
        var graph = schema.semanticGraph();
        this.function = (FunctionSymbol) call.targetFunction().flatMap(graph::symbol).orElseThrow();
        this.canonical = plan.ref(binding.signature().id());
        this.sequences = new boolean[call.children().size()];
        this.formalTypes = new TypeDescriptor[sequences.length];
        this.resultType = plan.effectiveType(function.returnType()).orElseThrow();
        this.dataset = binding.implementation().requiresDataset();
        argumentKeys = new Object[sequences.length];
        checkKeys = new Object[sequences.length];
        streamed = new SymbolRef[sequences.length];
        this.implementation = java.util.Objects.requireNonNull(binding.implementation().prepare(schema, call));
        boolean constant = dataset && binding.implementation().deterministic()
                && !implementation.dependsOnCurrentRow() && call.argumentPaths().isEmpty();
        for (int i = 0; i < sequences.length; i++) {
            var argument = graph.expression(call.children().get(i)).orElseThrow();
            // Only literal, declaration and already proven constant function inputs are shareable.
            argumentKeys[i] = switch (argument) {
                case LiteralExpression literal -> new Literal(literal.literalKind(), literal.lexeme());
                // Host parameters are frozen in this plan. Values are still checked on evaluation.
                case SymbolValueExpression symbol -> symbol.target();
                case FunctionCallExpression nested -> {
                    var child = bind(plan, nested, bound, constants);
                    if (child != null && child.implementation instanceof ValidationFunction.ClassPopulation
                            && child.resultKey != null && nested.children().size() == 1
                            && implementation instanceof ValidationFunction.WithObjectSets consumer
                            && consumer.acceptsPopulation(i)
                            && graph.expression(nested.children().getFirst()).orElseThrow() instanceof SymbolValueExpression literal
                            && graph.symbol(literal.target()).orElseThrow() instanceof guru.interlis.model.ClassSymbol) {
                        streamed[i] = plan.ref(literal.target());
                    }
                    yield child == null ? null : child.resultKey;
                }
                default -> null;
            };
            if (argumentKeys[i] == null) constant = false;
            formalTypes[i] = plan.effectiveType(function.parameters().get(i).typeId()).orElseThrow();
            sequences[i] = TypeCompatibility.acceptsStructureSequence(
                    plan.effectiveType(argument.typeId()).orElseThrow(),
                    formalTypes[i], function.languageVersion(), argument instanceof PathExpression,
                    id -> plan.effectiveType(id).orElseThrow());
            if (argumentKeys[i] != null && argument instanceof FunctionCallExpression) {
                checkKeys[i] = new InputCheck(argumentKeys[i], formalTypes[i].id(), sequences[i],
                        function.parameters().get(i).mandatory());
            }
        }
        resultKey = constant ? constants.computeIfAbsent(
                new ConstantCall(function.id(), List.of(argumentKeys)), ignored -> new Object()) : null;
    }

    SymbolRef canonical() { return canonical; }
    boolean dataset() { return dataset; }
    Object argumentKey(int index) { return argumentKeys[index]; }
    SymbolRef population(int index) { return streamed[index]; }
    TypeDescriptor resultType() { return resultType; }
    Object resultKey() { return resultKey; }

    FunctionSymbol declaration() {
        return function;
    }

    boolean sequence(int position) {
        return sequences[position];
    }

    boolean requiresRelations() { return implementation.requiresRelations(); }

    EvaluationResult invoke(List<TransferValue> arguments, RuntimeObjectSet[] sets, EvaluationFrame frame) {
        var plan = frame.plan();
        if (dataset && frame.session().isEmpty()) return MissingContext.POPULATION;
        for (int i = 0; i < arguments.size(); i++) {
            // Constant bags can contain thousands of geometries. Check them only once
            // per formal signature in this dataset.
            var state = checkKeys[i] == null || frame.session().isEmpty() ? null
                    : frame.session().orElseThrow().functions;
            if (state != null && state.checked.contains(checkKeys[i])) continue;
            var formal = function.parameters().get(i);
            if (sets != null && sets[i] != null) {
                if (streamed[i] != null) continue;
                if (formalTypes[i].kind() != guru.interlis.model.TypeKind.OBJECT_SET
                        || !(implementation instanceof ValidationFunction.WithObjectSets)) return Unsupported.INSTANCE;
                continue;
            }
            var argument = arguments.get(i);
            if (hasMalformedValue(argument, frame.visit())) {
                return new BlockedByViolation(frame.geometryLocation(List.of()));
            }
            var type = formalTypes[i];
            if (type.kind() == guru.interlis.model.TypeKind.OBJECT_SET && argument instanceof TransferValue.Structured) {
                // The compiler permits a single object at OBJECTS OF. THIS has a complete
                // row context, including derived values, basket domains and location.
                if (argument != frame.current() || !(implementation instanceof ValidationFunction.WithObjectSets)) {
                    return Unsupported.INSTANCE;
                }
                if (frame.partial()) return MissingContext.POPULATION;
                if (sets == null) sets = new RuntimeObjectSet[arguments.size()];
                sets[i] = new RuntimeObjectSet() {
                    @Override public java.util.OptionalLong count() { return java.util.OptionalLong.of(1); }
                    @Override public void forEach(java.util.function.Consumer<EvaluationFrame> visitor) {
                        frame.visit().run();
                        visitor.accept(frame);
                    }
                };
                continue;
            }
            // A checked LIST actual may supply a BAG parameter. Keep return checking exact.
            if (type instanceof guru.interlis.model.CollectionType collection
                    && collection.collectionKind() == guru.interlis.model.CollectionKind.BAG
                    && argument instanceof TransferValue.Repeated list && list.kind() == guru.interlis.model.CollectionKind.LIST)
                argument = new TransferValue.Repeated(collection.collectionKind(), list.values());
            boolean valid = sequences[i] && argument instanceof TransferValue.Repeated repeated
                    ? repeated.values().stream().allMatch(item -> RuntimeTypeChecks.accepts(
                            plan, type, true, item, frame.visit()))
                    : RuntimeTypeChecks.accepts(plan, type, formal.mandatory(), argument, frame.visit());
            if (!valid) {
                throw failure(canonical, "Function argument " + (i + 1) + " violates the bound signature", null);
            }
            if (state != null) state.checked.add(checkKeys[i]);
        }
        var cancellation = frame.cancellation();
        var context = new FunctionContext(frame, this);
        cancellation.throwIfCancellationRequested();
        TransferValue value;
        try {
            value = implementation instanceof ValidationFunction.WithObjectSets scoped
                    ? scoped.evaluateSets(new FunctionArguments(arguments, sets, this), context, cancellation)
                    : implementation.evaluate(List.copyOf(arguments), context, cancellation);
        } catch (FunctionContext.Unavailable unavailable) {
            return unavailable.result;
        } catch (OperationCancelledException | ValidationLimitException technical) {
            throw technical;
        } catch (RuntimeException provider) {
            throw failure(canonical, "Function implementation threw an exception", provider);
        }
        cancellation.throwIfCancellationRequested();
        if (value == null || !RuntimeTypeChecks.accepts(plan, resultType, function.returnMandatory(),
                value, frame.visit())) {
            throw failure(canonical, "Function result violates the bound signature", null);
        }
        if (context.evidence != null && value instanceof TransferValue.BooleanValue truth && !truth.value()) {
            return ExpressionEvaluator.bool(false, java.util.Optional.of(context.evidence));
        }
        if (value instanceof TransferValue.Reference && value == context.reference) {
            return new Known(value, java.util.Optional.of(context.referenceOrigin));
        }
        return ExpressionEvaluator.value(value, false);
    }

    private static boolean hasMalformedValue(TransferValue value, Runnable visit) {
        if (!(value instanceof TransferValue.Structured || value instanceof TransferValue.Repeated
                || value instanceof TransferGeometry || value instanceof TransferValue.Reference)) {
            return value instanceof TransferValue.Malformed;
        }
        var pending = new ArrayDeque<Iterator<? extends TransferValue>>();
        for (;;) {
            visit.run();
            if (value instanceof TransferValue.Malformed
                    || value instanceof TransferValue.Reference ref && ref.invalidOrderPosition().isPresent()) {
                return true;
            }
            var children = switch (value) {
                case TransferValue.Repeated list -> list.values().iterator();
                case TransferValue.Structured structure -> structure.values().values().iterator();
                case TransferGeometry geometry -> GeometryRules.lineAttributes(geometry, null, visit)
                        .map(GeometryRules.LineAttributes::value).iterator();
                default -> null;
            };
            if (children != null) {
                pending.push(children);
            }
            while (!pending.isEmpty() && !pending.peek().hasNext()) {
                pending.pop();
            }
            if (pending.isEmpty()) {
                return false;
            }
            value = pending.peek().next();
        }
    }

    private static FunctionEvaluationException failure(SymbolRef function, String message, Throwable cause) {
        return new FunctionEvaluationException(function, message, cause);
    }
}
