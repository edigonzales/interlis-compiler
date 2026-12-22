package guru.interlis.validation;

import guru.interlis.model.CardinalityUpper;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TransferValue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Uses the same indexed relation traversal and failure semantics as bound association paths. */
final class RolePredicate {
    private final DatasetRuleContext data;
    private final java.util.Map<Step, Lookup> steps = new java.util.HashMap<>();

    RolePredicate(DatasetRuleContext data) { this.data = data; }

    private record Step(SymbolRef association, RoleSlot from, RoleSlot to) { }

    Predicate<TransferValue.Structured> bind(SymbolRef root, List<String> names) {
        if (!root.snapshot().equals(data.plan.snapshotId()) || names.isEmpty()) {
            throw new IllegalArgumentException("Expected a role path from this schema");
        }
        var path = new ArrayList<Lookup>();
        var type = root;
        for (var name : names) {
            Step match = null;
            for (var association : data.plan.transferPlan().objects()) {
                data.visit();
                if (association.kind() != SymbolKind.ASSOCIATION) continue;
                var ends = association.slots().stream().filter(RoleSlot.class::isInstance)
                        .map(RoleSlot.class::cast).toList();
                if (ends.size() != 2) continue;
                for (int i = 0; i < 2; i++) {
                    var to = ends.get(i);
                    var from = ends.get(1 - i);
                    if (!to.role().name().value().equals(name)) continue;
                    var owner = type;
                    if (from.role().targetRoots().stream().noneMatch(id -> data.target(data.plan.ref(id), owner))) continue;
                    if (match != null || to.role().targetRoots().size() != 1
                            || !(to.role().cardinality().upper() instanceof CardinalityUpper.Finite limit)
                            || !limit.value().equals(java.math.BigInteger.ONE)) {
                        throw new FunctionContext.Unavailable(EvaluationResult.Unsupported.INSTANCE);
                    }
                    match = new Step(association.symbol(), from, to);
                }
            }
            if (match == null) throw new FunctionContext.Unavailable(EvaluationResult.Unsupported.INSTANCE);
            path.add(steps.computeIfAbsent(match, Lookup::new));
            type = data.plan.ref(match.to.role().targetRoots().getFirst());
        }
        return row -> {
            var current = data.functions.origins.get(row);
            if (current == null || !row.type().equals(root)) {
                throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.DATASET_REFERENCE);
            }
            var handle = current.handle();
            long basket = current.stored().basket();
            for (var lookup : path) {
                var target = lookup.resolve(handle, basket);
                if (target == null) return false;
                handle = target.handle();
                basket = target.basket();
            }
            return true;
        };
    }

    // A conjunction often follows the same prefix twice. Cache one successful hop per bound step.
    private final class Lookup {
        private final Step step;
        private ObjectHandle last;
        private StoredValueCodec.StoredObjectHeader target;

        Lookup(Step step) { this.step = step; }

        StoredValueCodec.StoredObjectHeader resolve(ObjectHandle source, long basket) {
            data.visit();
            if (source.equals(last)) return target;
            var result = data.relationTargets(source, basket, false, step.association.symbol(),
                    step.from.role().id(), step.to.role().id(),
                    () -> data.occurrence(source).location(List.of(new DataLocation.Slot(step.from.symbol()))));
            if (!(result instanceof EvaluationResult.KnownObjects objects)) throw new FunctionContext.Unavailable(result);
            if (objects.blocked().isPresent()) throw new FunctionContext.Unavailable(objects.blocked().orElseThrow());
            var handles = objects.firstTwo().get();
            if (handles.isEmpty() && step.to.role().cardinality().lower().signum() == 0) return null;
            if (handles.size() != 1) throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.DATASET_REFERENCE);
            target = data.completeHeader(handles.getFirst());
            last = source;
            return target;
        }
    }
}
