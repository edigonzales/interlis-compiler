package guru.interlis.validation;

import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.CollectionType;
import guru.interlis.model.ExistenceConstraint;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.GeometryKind;
import guru.interlis.model.GeometryType;
import guru.interlis.model.MandatoryConstraint;
import guru.interlis.model.PathExpression;
import guru.interlis.model.PathStep;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.RoleSymbol;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.UniquenessConstraint;
import guru.interlis.model.ViewSymbol;
import guru.interlis.transfer.RoleSlot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Proves which payloads can be reduced before the complete dataset is available. */
final class DatasetRetention {
    private final Map<SymbolRef, Set<SymbolRef>> projections;

    private DatasetRetention(Map<SymbolRef, Set<SymbolRef>> projections) {
        this.projections = Map.copyOf(projections);
    }

    static DatasetRetention compile(ValidationPlan plan) {
        if (plan.profile() != ValidationProfile.DATASET || !plan.bindings().parameters().isEmpty()
                || plan.hasPopulationExpressions() || plan.datasetRules().stream().anyMatch(rule -> switch (
                        rule.declaration().definition()) {
                    case UniquenessConstraint ignored -> false;
                    case ExistenceConstraint ignored -> false;
                    default -> true;
                })) {
            return new DatasetRetention(Map.of());
        }
        var targets = plan.hasDeferredPaths() ? possiblePathTargets(plan) : List.<List<SymbolId>>of();
        var projections = new HashMap<SymbolRef, Set<SymbolRef>>();
        for (var descriptor : plan.transferPlan().objects()) {
            var object = plan.object(descriptor.symbol());
            if (object != null && local(plan, object) && targets.stream().noneMatch(
                    roots -> ModelValueRules.specializes(plan, descriptor, roots))) {
                projections.put(descriptor.symbol(), new HashSet<>());
            }
        }
        for (var rule : plan.datasetRules()) {
            if (rule.declaration().definition() instanceof ExistenceConstraint existence) {
                var targetsOfExistence = existence.targets().stream()
                        .map(target -> plan.canonical(target.viewable())).toList();
                projections.keySet().removeIf(type -> rule.candidateTypes().contains(type)
                        || !targetsOfExistence.isEmpty() && ModelValueRules.specializes(plan,
                                plan.transferPlan().object(type).orElseThrow(), targetsOfExistence));
                continue;
            }
            var unique = (UniquenessConstraint) rule.declaration().definition();
            for (var type : rule.candidateTypes()) {
                var slots = projections.get(type);
                if (slots != null && !addUniqueSlots(plan, unique, plan.object(type), slots)) {
                    projections.remove(type);
                }
            }
        }
        for (var view : plan.views().values()) {
            if (!plan.subjects().selectsView(view.view())) continue;
            if (!(view.formation() instanceof ViewSymbol.Projection projection)
                    || view.inheritance().size() != 1 || !view.view().baseExtensions().isEmpty()) {
                return new DatasetRetention(Map.of());
            }
            var base = (ViewSymbol.Base) plan.symbol(projection.base()).orElseThrow();
            if (plan.views().containsKey(base.target())) return new DatasetRetention(Map.of());
            var roots = List.of(plan.canonical(base.target()));
            projections.entrySet().removeIf(entry -> {
                var object = plan.object(entry.getKey());
                return ModelValueRules.specializes(plan, object.descriptor(), roots)
                        && !addProjectionSlots(plan, view, object, entry.getValue());
            });
        }
        projections.replaceAll((type, slots) -> Set.copyOf(slots));
        return new DatasetRetention(projections);
    }

    /** Null means the full payload is needed. An empty set means the header suffices. */
    Set<SymbolRef> slots(SymbolRef type) {
        return projections.get(type);
    }

    private static boolean local(ValidationPlan plan, ObjectValidationPlan object) {
        var descriptor = object.descriptor();
        return (descriptor.kind() == SymbolKind.CLASS || descriptor.kind() == SymbolKind.STRUCTURE)
                && descriptor.slots().stream().noneMatch(RoleSlot.class::isInstance)
                && !plan.objectMayHaveDeferredChecks(descriptor.symbol())
                && object.fields().stream().noneMatch(field -> field.derived() || field.values().stream()
                        .anyMatch(value -> value.genericDomain().isPresent()
                                || !localType(value.type())));
    }

    private static boolean localType(guru.interlis.model.TypeDescriptor type) {
        return switch (type.kind()) {
            case TEXT, BOOLEAN, ALIGNMENT, NUMERIC, ENUMERATION, COORDINATE, BLACKBOX, OID,
                    FORMATTED, CLASS_VALUE, ATTRIBUTE_PATH, COLLECTION -> true;
            case STRUCTURE_VALUE -> !((StructureValueType) type).targetRoots().isEmpty();
            case GEOMETRY -> {
                var geometry = (GeometryType) type;
                yield geometry.lineAttributes().isEmpty() && geometry.geometryKind() != GeometryKind.AREA
                        && geometry.geometryKind() != GeometryKind.MULTIAREA;
            }
            default -> false;
        };
    }

    private static List<List<SymbolId>> possiblePathTargets(ValidationPlan plan) {
        var targets = new HashSet<List<SymbolId>>();
        // Paths can bind to signatures on abstract bases rather than a concrete transfer slot.
        for (var symbol : plan.transferPlan().schema().semanticGraph().symbols()) {
            if (symbol instanceof RoleSymbol role) {
                targets.add(role.targetRoots());
            } else if (symbol instanceof AttributeSymbol attribute) {
                var type = plan.effectiveType(attribute.declaredType()).orElse(null);
                while (type instanceof CollectionType collection) {
                    type = plan.effectiveType(collection.elementType()).orElse(null);
                }
                if (type instanceof ReferenceType reference) {
                    targets.add(reference.targetRoots());
                }
            }
        }
        return List.copyOf(targets);
    }

    // A projection only needs its filter, keys, conditions and independently checked
    // geometry. Follow virtual attributes back to the supplied object, never guessing
    // which fields a whole-object argument or an unresolved path might read.
    private static boolean addProjectionSlots(ValidationPlan plan, ViewPlan view, ObjectValidationPlan object,
                                              Set<SymbolRef> slots) {
        var pending = new java.util.ArrayDeque<>(view.view().selections());
        view.eagerAttributes().forEach(attribute -> pending.addAll(attribute.derivations()));
        for (var rule : view.constraints()) {
            switch (rule.definition()) {
                case MandatoryConstraint mandatory -> pending.add(mandatory.condition());
                case UniquenessConstraint unique -> {
                    unique.where().ifPresent(pending::add);
                    pending.addAll(unique.keys());
                }
                default -> { return false; }
            }
        }
        var visited = new HashSet<ExpressionId>();
        while (!pending.isEmpty()) {
            var id = pending.removeFirst();
            if (!visited.add(id)) continue;
            var program = plan.datasetExpression(id).orElse(null);
            if (program == null || plan.requiresDataset(program)) return false;
            for (var node : program.nodes().values()) {
                if (node instanceof FunctionCallExpression call && !call.argumentPaths().isEmpty()) return false;
                if (!(node instanceof PathExpression path)) continue;
                var steps = path.path().steps();
                int offset = steps.getFirst() instanceof PathStep.ThisStep ? 1 : 0;
                if (offset == steps.size()) return false;
                if (steps.get(offset) instanceof PathStep.ViewBaseStep) {
                    if (++offset == steps.size() || !(steps.get(offset) instanceof PathStep.AttributeStep step)) return false;
                    var field = plan.field(object, step.target());
                    if (field == null || field.derived()) return false;
                    slots.add(field.slot().symbol());
                } else if (steps.get(offset) instanceof PathStep.AttributeStep step) {
                    var attribute = plan.effectiveAttribute(view.view().id(), step.target());
                    if (attribute == null || attribute.derivations().isEmpty() || attribute.overrides().isPresent()) return false;
                    pending.addAll(attribute.derivations());
                } else {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean addUniqueSlots(ValidationPlan plan, UniquenessConstraint rule,
                                          ObjectValidationPlan object, Set<SymbolRef> slots) {
        if (object.descriptor().kind() != SymbolKind.CLASS || !rule.localKeys().isEmpty()) {
            return false;
        }
        for (var key : rule.keys()) {
            if (!addExpressionSlots(plan, key, object, slots)) {
                return false;
            }
        }
        return rule.where().isEmpty() || addExpressionSlots(plan, rule.where().orElseThrow(), object, slots);
    }

    private static boolean addExpressionSlots(ValidationPlan plan, ExpressionId expression, ObjectValidationPlan object,
                                              Set<SymbolRef> slots) {
        var program = plan.datasetExpression(expression).orElse(null);
        if (program == null || plan.requiresDataset(program) || program.requirements().populationRequired()) {
            return false;
        }
        for (var node : program.nodes().values()) {
            if (node instanceof FunctionCallExpression call && !call.argumentPaths().isEmpty()) {
                return false;
            }
            if (!(node instanceof PathExpression path)) {
                continue;
            }
            var steps = path.path().steps();
            int first = steps.getFirst() instanceof PathStep.ThisStep ? 1 : 0;
            if (first == steps.size() || !(steps.get(first) instanceof PathStep.AttributeStep attribute)) {
                return false;
            }
            var field = plan.field(object, attribute.target());
            if (field == null || field.derived()) {
                return false;
            }
            // Keep the entire first field for paths into a retained structure or collection.
            for (int i = first + 1; i < steps.size(); i++) {
                if (!(steps.get(i) instanceof PathStep.AttributeStep || steps.get(i) instanceof PathStep.IndexStep)) {
                    return false;
                }
            }
            slots.add(field.slot().symbol());
        }
        return true;
    }
}
