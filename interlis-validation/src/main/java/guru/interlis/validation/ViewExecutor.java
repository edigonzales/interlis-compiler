package guru.interlis.validation;

import guru.interlis.model.GeometryType;
import guru.interlis.model.MandatoryConstraint;
import guru.interlis.model.SetConstraint;
import guru.interlis.model.SymbolId;
import guru.interlis.model.ViewSymbol;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.ValidationSession.ValuePath;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

final class ViewExecutor {
    private final DatasetRuleContext dataset;
    private int groupRun;
    private int uniqueRun;

    ViewExecutor(DatasetRuleContext dataset) {
        this.dataset = dataset;
    }

    void check(ValidationSession report) {
        for (var view : dataset.plan.views().values()) {
            if (!dataset.selectsView(view.view())) {
                continue;
            }
            if (view.formation() instanceof ViewSymbol.Inspection inspection && inspection.area()) {
                report.recordUnavailableView(view);
                continue;
            }
            var uniqueOrdinals = new LinkedHashMap<SymbolId, Integer>();
            var sets = new LinkedHashMap<SymbolId, ProjectionSet>();
            for (var rule : view.constraints()) {
                if (rule.definition() instanceof guru.interlis.model.UniquenessConstraint unique && !unique.keys().isEmpty()) {
                    uniqueOrdinals.put(rule.id(), ++uniqueRun);
                } else if (rule.definition() instanceof SetConstraint set) {
                    sets.put(rule.id(), new ProjectionSet(view, set));
                }
            }
            var rowOrdinal = new long[1];
            open(view, row -> {
                long ordinal = ++rowOrdinal[0];
                var frame = frame(row);
                for (var attribute : view.eagerAttributes()) {
                    var result = DerivedValueResolver.resolve(attribute, frame);
                    report.recordViewGeometry(row, attribute, result, dataset::visit);
                }
                for (var rule : view.constraints()) {
                    if (rule.definition() instanceof MandatoryConstraint mandatory) {
                        var result = dataset.program(mandatory.condition()).map(program -> program.evaluate(frame))
                                .orElse(EvaluationResult.Unsupported.INSTANCE);
                        report.recordViewConstraint(row, rule, result);
                    } else if (rule.definition() instanceof SetConstraint) {
                        sets.get(rule.id()).select(row, frame);
                    } else if (rule.definition() instanceof guru.interlis.model.UniquenessConstraint unique
                            && uniqueOrdinals.containsKey(rule.id())) {
                        checkUnique(row, frame, rule, unique, uniqueOrdinals.get(rule.id()), ordinal, report);
                    } else {
                        report.recordViewConstraint(row, rule, EvaluationResult.Unsupported.INSTANCE);
                    }
                }
            }, (row, result) -> {
                for (var declaration : view.constraints()) {
                    var set = sets.get(declaration.id());
                    if (set != null) set.failure = result;
                    else report.recordViewConstraint(row, declaration, result);
                }
            }, 0);
            for (var rule : view.constraints()) {
                var set = sets.get(rule.id());
                if (set != null) report.recordViewSet(view, rule, set.evaluate(), set.members.size());
                var ordinal = uniqueOrdinals.get(rule.id());
                if (ordinal != null) {
                    reportUniqueGroups(rule, ordinal, report);
                }
            }
        }
    }

    private void checkUnique(ViewRow row, EvaluationFrame frame, guru.interlis.model.ConstraintSymbol declaration,
                             guru.interlis.model.UniquenessConstraint unique, int ordinal, long rowOrdinal,
                             ValidationSession report) {
        var status = ValidationCoverage.ConstraintStatus.CHECKED;
        if (unique.where().isPresent()) {
            var condition = dataset.program(unique.where().orElseThrow()).map(program -> program.evaluate(frame))
                    .orElse(EvaluationResult.Unsupported.INSTANCE);
            if (!isTrue(condition)) {
                report.recordViewUnique(row, declaration, unknown(condition) ? gap(condition) : status);
                return;
            }
        }
        var origin = row.origins().getFirst();
        var semantics = dataset.semantics(origin);
        var keys = new java.util.ArrayList<CanonicalKey>();
        for (var expression : unique.keys()) {
            var program = dataset.program(expression);
            if (program.isEmpty()) {
                report.recordViewUnique(row, declaration, ValidationCoverage.ConstraintStatus.UNSUPPORTED_EXPRESSION);
                return;
            }
            var value = program.orElseThrow().evaluate(frame);
            if (value instanceof EvaluationResult.UndefinedByData) {
                report.recordViewUnique(row, declaration, status);
                return;
            }
            var type = dataset.plan.effectiveType(program.orElseThrow().expression().typeId()).orElseThrow();
            if (!(semantics.key(value, type) instanceof ValueSemantics.Known key)) {
                report.recordViewUnique(row, declaration, gap(value));
                return;
            }
            keys.add(key.key());
        }
        long scope = unique.basket() ? origin.stored().basket() : 0;
        var key = dataset.indexKey((byte) 9, ordinal, scope, semantics.tuple(keys));
        long handle = origin.handle().ordinal();
        var group = dataset.temporary.get(key).map(ViewUniqueGroup::read)
                .orElseGet(() -> new ViewUniqueGroup(0, handle, rowOrdinal, 0, 0));
        long witness = group.witness();
        long witnessRow = group.witnessRow();
        if (group.size() > 0 && (witness == 0 || witness == group.subject())) {
            long distinct = row.origins().stream().mapToLong(candidate -> candidate.handle().ordinal())
                    .filter(candidate -> candidate != group.subject()).findFirst().orElse(0);
            if (distinct != 0 || witness == 0) {
                witness = distinct == 0 ? handle : distinct;
                witnessRow = rowOrdinal;
            }
        }
        var updated = new ViewUniqueGroup(Math.incrementExact(group.size()), group.subject(), group.subjectRow(),
                witness, witnessRow);
        dataset.temporary.put(key, updated.bytes());
        report.recordViewUnique(row, declaration, status);
    }

    private void reportUniqueGroups(guru.interlis.model.ConstraintSymbol declaration, int ordinal,
                                    ValidationSession report) {
        var lower = java.nio.ByteBuffer.allocate(1 + Integer.BYTES).put((byte) 9).putInt(ordinal).array();
        var upper = java.nio.ByteBuffer.allocate(1 + Integer.BYTES).put((byte) 9)
                .putInt(Math.incrementExact(ordinal)).array();
        try (var cursor = dataset.temporary.scan(lower, java.util.Optional.of(upper))) {
            for (var next = cursor.next(); next.isPresent(); next = cursor.next()) {
                dataset.visit();
                var group = ViewUniqueGroup.read(next.orElseThrow().value());
                if (group.size() < 2) {
                    continue;
                }
                var first = dataset.retainedOccurrence(new ObjectHandle(group.subject()));
                var witness = dataset.retainedOccurrence(new ObjectHandle(group.witness()));
                var arguments = new java.util.ArrayList<>(witness.witness());
                arguments.add(Long.toString(group.size()));
                if (group.subject() == group.witness()) {
                    arguments.add(Long.toString(group.subjectRow()));
                    arguments.add(Long.toString(group.witnessRow()));
                }
                report.constraintViolation(declaration, ValidationCode.DATASET_UNIQUE_DUPLICATE,
                        first.location(List.of()), arguments, Optional.empty());
            }
        }
    }

    private record ViewUniqueGroup(long size, long subject, long subjectRow, long witness, long witnessRow) {
        static ViewUniqueGroup read(byte[] bytes) {
            var value = ByteBuffer.wrap(bytes);
            return new ViewUniqueGroup(value.getLong(), value.getLong(), value.getLong(), value.getLong(), value.getLong());
        }

        byte[] bytes() {
            return ByteBuffer.allocate(5 * Long.BYTES)
                    .putLong(size).putLong(subject).putLong(subjectRow).putLong(witness).putLong(witnessRow).array();
        }
    }

    private static ValidationCoverage.ConstraintStatus gap(EvaluationResult result) {
        return switch (result) {
            case EvaluationResult.MissingContext _ -> ValidationCoverage.ConstraintStatus.MISSING_RUNTIME_CONTEXT;
            case EvaluationResult.BlockedByViolation _ -> ValidationCoverage.ConstraintStatus.INCOMPLETE_CONTEXT;
            default -> ValidationCoverage.ConstraintStatus.UNSUPPORTED_VALUE;
        };
    }

    private void open(ViewPlan view, Consumer<ViewRow> consumer,
                      java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided, int depth) {
        dataset.visit();
        if (depth > 128) {
            throw new ValidationLimitException("View dependency depth exceeds the validation budget");
        }
        // Selection-free views need no additional frame for each candidate.
        boolean unfiltered = view.inheritance().stream().allMatch(v -> v.selections().isEmpty());
        Consumer<ViewRow> selected = unfiltered ? consumer : row -> {
            var result = selection(view, row);
            if (isTrue(result)) {
                consumer.accept(row);
            } else if (unknown(result)) {
                undecided.accept(row, result);
            }
        };
        switch (view.formation()) {
            case ViewSymbol.Projection projection -> base(view, projection.base(), selected, undecided, depth);
            case ViewSymbol.Union union -> union.bases().forEach(base -> base(view, base, selected, undecided, depth));
            case ViewSymbol.Join join -> join(view, join, 0, new ViewRow(view.view().id(), Map.of(), List.of()),
                    row -> {
                        consumer.accept(row);
                        return true;
                    }, undecided, depth, false);
            case ViewSymbol.Aggregation aggregate -> aggregate(view, aggregate, selected, undecided, depth);
            case ViewSymbol.Inspection inspection -> {
                if (!inspection.area()) {
                    inspect(view, inspection, selected, undecided, depth);
                }
            }
        }
    }

    private void base(ViewPlan view, SymbolId baseId, Consumer<ViewRow> consumer,
                      java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided, int depth) {
        var base = (ViewSymbol.Base) dataset.plan.symbol(baseId).orElseThrow();
        var virtual = dataset.plan.views().get(base.target());
        if (virtual != null) {
            open(virtual, parent -> {
                var values = new LinkedHashMap<>(parent.bases());
                var data = new TransferValue.Structured(dataset.plan.ref(parent.view()), Map.of());
                values.put(baseId, new ViewRow.Base(data, parent.origins().getFirst(), parent.parents(),
                        java.util.Optional.of(parent)));
                consumer.accept(new ViewRow(view.view().id(), values, parent.origins(), List.of(),
                        OptionalLong.empty(), java.util.Set.of(), parent.inspectionPath()));
            }, undecided, depth + 1);
            return;
        }
        var root = dataset.plan.ref(base.target());
        var types = dataset.populationTypes().stream().filter(type -> dataset.target(root, type))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        dataset.forViewCandidates(types, occurrence -> {
            consumer.accept(projection(view, baseId, occurrence));
        });
    }

    private ViewRow projection(ViewPlan view, SymbolId baseId, DatasetRuleContext.Occurrence occurrence) {
        var data = new ViewRow.Base(occurrence.data(), occurrence);
        var values = new LinkedHashMap<SymbolId, ViewRow.Base>();
        values.put(baseId, data);
        for (var ancestor : view.inheritance()) {
            for (var extension : ancestor.baseExtensions()) {
                if (!extension.base().equals(baseId)) {
                    continue;
                }
                for (var id : extension.extensions()) {
                    var alias = (ViewSymbol.Base) dataset.plan.symbol(id).orElseThrow();
                    if (dataset.target(dataset.plan.ref(alias.target()), occurrence)) {
                        values.put(id, data);
                    }
                }
            }
        }
        return new ViewRow(view.view().id(), values, List.of(occurrence));
    }

    // Evaluate WHERE once. Keep handles, not virtual rows or the geometry payload of a file-backed dataset.
    private final class ProjectionSet implements RuntimeObjectSet {
        private final ViewPlan view;
        private final SetConstraint rule;
        private final java.util.ArrayList<ObjectHandle> members = new java.util.ArrayList<>();
        private EvaluationResult failure;

        ProjectionSet(ViewPlan view, SetConstraint rule) {
            this.view = view;
            this.rule = rule;
            if (!(view.formation() instanceof ViewSymbol.Projection projection)
                    || rule.scope() == SetConstraint.SetConstraintScope.BASKET
                    || dataset.program(rule.condition()).isEmpty()
                    || rule.where().isPresent() && rule.where().flatMap(dataset::program).isEmpty()) {
                failure = EvaluationResult.Unsupported.INSTANCE;
                return;
            }
            var base = (ViewSymbol.Base) dataset.plan.symbol(projection.base()).orElseThrow();
            if (!(dataset.plan.symbol(base.target()).orElseThrow() instanceof guru.interlis.model.ClassSymbol)) {
                failure = EvaluationResult.Unsupported.INSTANCE;
            } else if (!dataset.suppliedPopulation(dataset.plan.ref(base.target()), true)) {
                failure = EvaluationResult.MissingContext.POPULATION;
            }
        }

        void select(ViewRow row, EvaluationFrame frame) {
            if (failure != null) return;
            var source = row.origins().getFirst();
            if (source.partial() || source.embeddedLink() != null) {
                failure = EvaluationResult.MissingContext.POPULATION;
                return;
            }
            if (rule.where().isPresent()) {
                var selected = dataset.program(rule.where().orElseThrow()).orElseThrow().evaluate(frame);
                if (unknown(selected)) failure = selected;
                if (!isTrue(selected)) return;
            }
            members.add(source.handle());
        }

        @Override public OptionalLong count() { return OptionalLong.of(members.size()); }

        @Override public void forEach(Consumer<EvaluationFrame> visitor) {
            var base = ((ViewSymbol.Projection) view.formation()).base();
            for (var handle : members) {
                dataset.visit();
                visitor.accept(frame(projection(view, base, dataset.occurrence(handle))));
            }
        }

        @Override public Optional<GeometryEngine.Source> geometries(
                GeometrySelection paths, GeometrySelection.Availability availability) {
            if (!paths.holders().isEmpty() || paths.values().size() != 1) return Optional.empty();
            var field = dataset.plan.effectiveAttribute(view.view().id(), paths.values().getFirst());
            if (field == null || !(dataset.plan.effectiveType(field.declaredType()).orElse(null) instanceof GeometryType type)
                    || !GeometryRules.standardForms(GeometryRules.forms(dataset.plan, type))) {
                return Optional.empty();
            }
            var base = ((ViewSymbol.Projection) view.formation()).base();
            var slot = new DataLocation.Slot(dataset.plan.ref(field.id()));
            return Optional.of(new GeometryEngine.Source() {
                @Override public boolean complete() { return !availability.missing; }
                @Override public boolean reportLocalFindings() { return true; }

                @Override public GeometryEngine.Cursor open() {
                    var selected = members.iterator();
                    return new GeometryEngine.Cursor() {
                        @Override public Optional<GeometryEngine.Input> next() {
                            while (selected.hasNext()) {
                                dataset.visit();
                                var origin = dataset.occurrence(selected.next());
                                var row = frame(projection(view, base, origin));
                                var result = DerivedValueResolver.resolve(field, row);
                                if (result instanceof EvaluationResult.Known known
                                        && known.value() instanceof TransferGeometry geometry) {
                                    return Optional.of(GeometryParameters.input(geometry, type,
                                            row.geometryLocation(List.of(slot)), field.languageVersion(),
                                            id -> GeometryParameters.coordinate(dataset.plan, row.domains(), id),
                                            row.partial()));
                                }
                                if (result instanceof EvaluationResult.BlockedByViolation blocked) {
                                    availability.omit(blocked.cause());
                                } else if (!(result instanceof EvaluationResult.UndefinedByData)) {
                                    availability.missing = true;
                                }
                            }
                            return Optional.empty();
                        }

                        @Override public void close() { }
                    };
                }
            });
        }

        EvaluationResult evaluate() {
            if (failure != null) return failure;
            var scope = new EvaluationFrame(dataset.plan, TransferValue.Undefined.INSTANCE, false, dataset::visit,
                    count(), dataset.cancellation()).withPopulations(dataset,
                    (type, explicit) -> explicit ? OptionalLong::empty : this);
            return dataset.program(rule.condition()).orElseThrow().evaluate(scope);
        }
    }

    private EvaluationResult selection(ViewPlan view, ViewRow row) {
        var frame = frame(row);
        for (var ancestor : view.inheritance()) {
            for (var id : ancestor.selections()) {
                var result = dataset.program(id).map(program -> program.evaluate(frame))
                        .orElse(EvaluationResult.Unsupported.INSTANCE);
                if (!isTrue(result)) {
                    return result;
                }
            }
        }
        return ExpressionEvaluator.bool(true);
    }

    private static boolean isTrue(EvaluationResult result) {
        return result instanceof EvaluationResult.Known known
                && known.value() instanceof TransferValue.BooleanValue value && value.value();
    }

    private static boolean unknown(EvaluationResult result) {
        return !(result instanceof EvaluationResult.Known || result instanceof EvaluationResult.UndefinedByData);
    }

    private JoinOutcome join(ViewPlan view, ViewSymbol.Join join, int position, ViewRow prefix,
                             java.util.function.Predicate<ViewRow> consumer,
                             java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided,
                             int depth, boolean nullPartner) {
        dataset.visit();
        if (position > 128) {
            throw new ValidationLimitException("Join arity exceeds the validation depth budget");
        }
        if (position == join.bases().size()) {
            var result = selection(view, prefix);
            if (isTrue(result) || nullPartner && result instanceof EvaluationResult.UndefinedByData undefined
                    && undefined.nullPartner()) {
                return consumer.test(prefix) ? JoinOutcome.MATCH : JoinOutcome.NO_MATCH;
            }
            if (unknown(result)) {
                undecided.accept(prefix, result);
                return JoinOutcome.UNKNOWN;
            }
            return JoinOutcome.NO_MATCH;
        }
        var base = join.bases().get(position);
        var binding = (ViewSymbol.Base) dataset.plan.symbol(base).orElseThrow();
        var outcome = new JoinOutcome[] {JoinOutcome.NO_MATCH};
        base(view, base, next -> {
            var values = new LinkedHashMap<>(prefix.bases());
            values.putAll(next.bases());
            var origins = new java.util.ArrayList<>(prefix.origins());
            origins.addAll(next.origins());
            var first = prefix.origins().isEmpty() ? next : prefix;
            var joined = new ViewRow(view.view().id(), values, origins, List.of(), OptionalLong.empty(),
                    prefix.nullBases(), first.inspectionPath());
            var evaluated = join(view, join, position + 1, joined, consumer, undecided, depth, nullPartner);
            outcome[0] = outcome[0].merge(evaluated);
        }, (row, result) -> {
            outcome[0] = outcome[0].merge(JoinOutcome.UNKNOWN);
            undecided.accept(prefix.origins().isEmpty() ? row : prefix, result);
        }, depth);
        if (outcome[0] == JoinOutcome.NO_MATCH && binding.orNull() && !prefix.origins().isEmpty()) {
            if (dataset.populationClosed(dataset.plan.ref(binding.target()))) {
                var nullBases = new java.util.HashSet<>(prefix.nullBases());
                nullBases.add(base);
                var nullable = new ViewRow(prefix.view(), prefix.bases(), prefix.origins(),
                        prefix.parents(), prefix.groupSize(), nullBases, prefix.inspectionPath());
                return join(view, join, position + 1, nullable, consumer, undecided, depth, true);
            }
            undecided.accept(prefix, EvaluationResult.MissingContext.POPULATION);
            return JoinOutcome.UNKNOWN;
        }
        return outcome[0];
    }

    private enum JoinOutcome {
        NO_MATCH, UNKNOWN, MATCH;

        JoinOutcome merge(JoinOutcome other) {
            return ordinal() >= other.ordinal() ? this : other;
        }
    }

    private void aggregate(ViewPlan view, ViewSymbol.Aggregation aggregate, Consumer<ViewRow> consumer,
                           java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided, int depth) {
        int run = ++groupRun;
        var prefix = java.nio.ByteBuffer.allocate(1 + Integer.BYTES).put((byte) 8).putInt(run).array();
        var upper = java.nio.ByteBuffer.allocate(1 + Integer.BYTES).put((byte) 8).putInt(run + 1).array();
        var binding = (ViewSymbol.Base) dataset.plan.symbol(aggregate.base()).orElseThrow();
        boolean virtual = dataset.plan.views().containsKey(binding.target());
        var ordinal = new long[1];
        base(view, aggregate.base(), row -> {
            long position = ++ordinal[0];
            var key = groupKey(aggregate, row, prefix, undecided);
            if (key == null) {
                return;
            }
            var old = dataset.keys.get(key).map(java.nio.ByteBuffer::wrap);
            long count = old.map(java.nio.ByteBuffer::getLong).orElse(0L);
            long representative = old.map(java.nio.ByteBuffer::getLong)
                    .orElseGet(() -> virtual ? position : row.origins().getFirst().handle().ordinal());
            dataset.keys.put(key, java.nio.ByteBuffer.allocate(2 * Long.BYTES).putLong(Math.addExact(count, 1))
                    .putLong(representative).array());
        }, undecided, depth);
        if (virtual) {
            ordinal[0] = 0;
            base(view, aggregate.base(), row -> {
                long position = ++ordinal[0];
                var key = groupKey(aggregate, row, prefix, (ignored, result) -> { });
                if (key == null) {
                    return;
                }
                var data = java.nio.ByteBuffer.wrap(dataset.keys.get(key).orElseThrow());
                long count = data.getLong();
                if (data.getLong() == position) {
                    consumer.accept(new ViewRow(view.view().id(), row.bases(), row.origins(),
                            row.parents(), OptionalLong.of(count), row.nullBases(), row.inspectionPath()));
                }
            }, (ignored, result) -> { }, depth);
            return;
        }
        try (var cursor = dataset.keys.scan(prefix, java.util.Optional.of(upper))) {
            for (var entry = cursor.next(); entry.isPresent(); entry = cursor.next()) {
                dataset.visit();
                var data = java.nio.ByteBuffer.wrap(entry.orElseThrow().value());
                var count = data.getLong();
                var representative = dataset.occurrence(new ObjectHandle(data.getLong()));
                consumer.accept(new ViewRow(view.view().id(), Map.of(aggregate.base(),
                        new ViewRow.Base(representative.object().data(), representative)),
                        List.of(representative), List.of(), OptionalLong.of(count)));
            }
        }
    }

    private byte[] groupKey(ViewSymbol.Aggregation aggregate, ViewRow row, byte[] prefix,
                            java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided) {
        var semantics = dataset.semantics(row.origins().getFirst());
        var keys = new java.util.ArrayList<CanonicalKey>();
        for (var id : aggregate.equal()) {
            var program = dataset.program(id);
            if (program.isEmpty()) {
                undecided.accept(row, EvaluationResult.Unsupported.INSTANCE);
                return null;
            }
            var expression = program.orElseThrow();
            var result = expression.evaluate(frame(row));
            if (result instanceof EvaluationResult.UndefinedByData) {
                keys.add(new CanonicalKey(new byte[0]));
                continue;
            }
            var type = dataset.plan.effectiveType(expression.expression().typeId()).orElseThrow();
            if (!(semantics.key(result, type) instanceof ValueSemantics.Known key)) {
                undecided.accept(row, unknown(result) ? result : EvaluationResult.Unsupported.INSTANCE);
                return null;
            }
            keys.add(key.key());
        }
        var encoded = semantics.tuple(keys).bytes();
        return java.nio.ByteBuffer.allocate(prefix.length + encoded.length).put(prefix).put(encoded).array();
    }

    private void inspect(ViewPlan view, ViewSymbol.Inspection inspection, Consumer<ViewRow> consumer,
                         java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided, int depth) {
        var path = dataset.plan.boundPath(inspection.path()).orElseThrow();
        base(view, inspection.base(), row -> {
            var bound = row.bases().get(inspection.base());
            inspectPath(row, inspection.base(), bound.value(), path.path().steps(),
                    0, List.of(), row.inspectionPath(), frame(row).forBase(bound), consumer, undecided);
        }, undecided, depth);
    }

    private void inspectPath(ViewRow row, SymbolId base, TransferValue current, List<guru.interlis.model.PathStep> steps,
                             int position, List<TransferValue.Structured> parents, ValuePath path, EvaluationFrame frame,
                             Consumer<ViewRow> consumer,
                             java.util.function.BiConsumer<ViewRow, EvaluationResult> undecided) {
        dataset.visit();
        if (position > 128 || parents.size() > 128) {
            throw new ValidationLimitException("Inspection path exceeds the validation depth budget");
        }
        if (current instanceof TransferValue.Repeated repeated) {
            int index = 0;
            for (var member : repeated.values()) {
                var element = new ValuePath(path, new DataLocation.Index(++index));
                inspectPath(row, base, member, steps, position, parents, element, frame, consumer, undecided);
            }
        } else if (current instanceof TransferValue.Structured structure) {
            if (position == steps.size()) {
                consumer.accept(new ViewRow(row.view(), Map.of(base, new ViewRow.Base(structure, row.bases().get(base).origin(),
                        parents, Optional.empty())), row.origins(), parents, OptionalLong.empty(), java.util.Set.of(), path));
            } else if (steps.get(position) instanceof guru.interlis.model.PathStep.AttributeStep attribute) {
                var result = ExpressionEvaluator.attribute(frame.withCurrent(structure), structure, attribute.target());
                if (result instanceof EvaluationResult.Known known) {
                    List<TransferValue.Structured> next;
                    if (parents.isEmpty()) {
                        next = List.of(structure);
                    } else {
                        var chain = new java.util.ArrayList<TransferValue.Structured>(parents.size() + 1);
                        chain.addAll(parents);
                        chain.add(structure);
                        next = List.copyOf(chain);
                    }
                    var field = new ValuePath(path, new DataLocation.Slot(dataset.plan.ref(attribute.target())));
                    // Share the parent chain and field path across all siblings.
                    inspectPath(row, base, known.value(), steps, position + 1, next, field,
                            frame, consumer, undecided);
                } else if (!(result instanceof EvaluationResult.UndefinedByData)) {
                    undecided.accept(row, result);
                }
            } else if (steps.get(position) instanceof guru.interlis.model.PathStep.ThisStep
                    || steps.get(position) instanceof guru.interlis.model.PathStep.ViewBaseStep) {
                inspectPath(row, base, current, steps, position + 1, parents, path, frame, consumer, undecided);
            } else {
                undecided.accept(row, EvaluationResult.Unsupported.INSTANCE);
            }
        }
    }

    private EvaluationFrame frame(ViewRow row) {
        return EvaluationFrame.forView(dataset, row);
    }
}
