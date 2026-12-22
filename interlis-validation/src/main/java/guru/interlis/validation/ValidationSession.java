package guru.interlis.validation;

import guru.interlis.diagnostics.Severity;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.CardinalityUpper;
import guru.interlis.model.CollectionType;
import guru.interlis.model.CoordinateType;
import guru.interlis.model.ConstraintSymbol;
import guru.interlis.model.DomainConstraint;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.MandatoryConstraint;
import guru.interlis.model.GeometryType;
import guru.interlis.model.Modifier;
import guru.interlis.model.OidKind;
import guru.interlis.model.OidRule;
import guru.interlis.model.RoleSymbol;
import guru.interlis.model.TopicSymbol;
import guru.interlis.model.OidType;
import guru.interlis.model.Origin;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.validation.ValidationCoverage.ConstraintStatus;
import guru.interlis.model.TypeKind;
import guru.interlis.model.UniquenessConstraint;
import guru.interlis.model.SymbolRef;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRange;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferIdentity.IdOrigin;
import guru.interlis.transfer.TransferIdentity.TransferId;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferValue.InvalidGeometry;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static guru.interlis.validation.ValidationCode.*;
import static guru.interlis.validation.ValidationCoverage.RuleFamily.*;
import static guru.interlis.validation.ValidationReport.Result.FAILED_CHECKED_SCOPE;
import static guru.interlis.validation.ValidationReport.Result.PASSED_CHECKED_SCOPE;

/** One single-caller validation run. A session retains only the active basket and bounded report state. */
public final class ValidationSession implements AutoCloseable {
    private enum State { BEFORE_TRANSFER, BETWEEN_BASKETS, IN_BASKET, AFTER_END, FINISHED, FAILED, CLOSED }

    private final ValidationPlan plan;
    private final ValidationOptions options;
    private final RelationProjector relations;
    private final boolean bareLinkRules;
    private final List<ValidationDiagnostic> examples = new ArrayList<>();
    private final Map<SlotKey, Counter> checked = new LinkedHashMap<>();
    private final Map<SlotKey, Counter> incomplete = new LinkedHashMap<>();
    private final Map<SlotKey, Counter> missingRuntime = new LinkedHashMap<>();
    private final Map<ConstraintKey, Counter> constraints = new LinkedHashMap<>();
    private final Map<SlotKey, Counter> unsupported = new LinkedHashMap<>();
    private final Map<ConstraintKey, Counter> uncheckedDerivedLineRules = new LinkedHashMap<>();
    // Only these lookup keys are mutable. Each ordered map owns a separate key for every observed entry.
    private final SlotKey slotLookup = new SlotKey();
    private final ConstraintKey constraintLookup = new ConstraintKey();
    private State state = State.BEFORE_TRANSFER;
    private Optional<SourceId> source = Optional.empty();
    private BasketContext basket;
    private long baskets;
    private long objects;
    private final ValidationDiagnosticSink sink;
    private long violations;
    private long diagnostics;

    ValidationSession(ValidationPlan plan, ValidationOptions options, ValidationDiagnosticSink sink) {
        this.sink = sink;
        this.plan = plan;
        this.options = options;
        this.relations = new RelationProjector(plan);
        this.bareLinkRules = plan.transferPlan().objects().stream()
                .filter(type -> type.kind() == SymbolKind.ASSOCIATION && type.transferable())
                .map(type -> plan.object(type.symbol()))
                .anyMatch(object -> object != null && (!object.fields().isEmpty() || !object.constraints().isEmpty()));
    }

    /**
     * Validates one non-null event synchronously using the non-null cancellation
     * token. The caller supplies structurally decoded events for the plan's schema
     * revision. The session does not retain an object after the call returns.
     * Hosts that obtain events from a reader must confirm EOF before publishing
     * the report. Failure makes this session terminal; close remains available.
     *
     * @throws ValidationStreamException if the context, event order, or local geometry provider contract is invalid
     * @throws ValidationLimitException if a remaining value or evaluation limit is exceeded
     * @throws guru.interlis.execution.OperationCancelledException on cancellation
     */
    public void accept(TransferEvent event, CancellationToken cancellation) {
        accept(event, cancellation, false);
    }

    /** Accepts dataset events whose supplied numbers already use the selected validation policy. */
    void acceptPrepared(TransferEvent event, CancellationToken cancellation) {
        accept(event, cancellation, true);
    }

    private void accept(TransferEvent event, CancellationToken cancellation, boolean prepared) {
        requireActive();
        try {
            Objects.requireNonNull(cancellation, "cancellation").throwIfCancellationRequested();
            switch (Objects.requireNonNull(event, "event")) {
                case TransferEvent.StartTransfer start -> {
                    require(State.BEFORE_TRANSFER);
                    source = start.source();
                    state = State.BETWEEN_BASKETS;
                }
                case TransferEvent.StartBasket start -> {
                    require(State.BETWEEN_BASKETS);
                    basket = BasketContext.of(start, plan);
                    checkBasketIdentity();
                    baskets = Math.incrementExact(baskets);
                    state = State.IN_BASKET;
                }
                case TransferEvent.ObjectEvent object -> {
                    require(State.IN_BASKET);
                    inspectObject(object, cancellation, prepared);
                }
                case TransferEvent.EndBasket end -> {
                    require(State.IN_BASKET);
                    if (!basket.start().id().equals(end.id())) {
                        throw new ValidationStreamException("EndBasket does not match the active basket");
                    }
                    basket = null;
                    state = State.BETWEEN_BASKETS;
                }
                case TransferEvent.EndTransfer ignored -> {
                    require(State.BETWEEN_BASKETS);
                    state = State.AFTER_END;
                }
            }
        } catch (RuntimeException failure) {
            clearContext();
            // The dataset owner snapshots bounded findings before closing this session.
            if (!prepared) examples.clear();
            state = State.FAILED;
            throw failure;
        }
    }

    /** Uses a fresh session to inspect the object without running basket rules. */
    ValidationReport validateObject(TransferEvent.StartBasket start, TransferEvent.ObjectEvent object,
                                    CancellationToken cancellation) {
        require(State.BEFORE_TRANSFER);
        cancellation.throwIfCancellationRequested();
        basket = BasketContext.of(start, plan);
        inspectObject(object, cancellation, false);
        cancellation.throwIfCancellationRequested();
        return completedReport(List.of(), Optional.empty());
    }

    /** Returns the completed report once, after EndTransfer. Early finish makes the session terminal. */
    public ValidationReport finish() {
        requireActive();
        try {
            require(State.AFTER_END);
            return completedReport(List.of(), Optional.empty());
        } catch (RuntimeException failure) {
            clear();
            state = State.FAILED;
            throw failure;
        }
    }

    void finishDatasetInput() {
        require(State.AFTER_END);
        source = Optional.empty();
        state = State.BEFORE_TRANSFER;
    }

    ValidationReport finishDataset(List<DatasetRuleCoverage> datasetCoverage, DatasetScope scope) {
        require(State.BEFORE_TRANSFER);
        var coverage = new ArrayList<>(datasetCoverage);
        uncheckedDerivedLineRules.forEach((rule, occurrences) -> coverage.add(new DatasetRuleCoverage(
                new RuleKey(plan.ref(rule.declaration), rule.owner, Optional.empty()),
                DatasetRuleCoverage.ScopeKind.DATASET, DatasetRuleCoverage.Outcome.UNSUPPORTED,
                1, occurrences.value, 0, 0, occurrences.value)));
        return completedReport(coverage, Optional.of(scope));
    }

    /** Evaluates the location synchronously for violations and the first example of an open rule. */
    void relationCardinality(SymbolRef type, Symbol declaration, Supplier<DataLocation> location, long targets,
                             guru.interlis.model.Cardinality bounds, Optional<String> gap) {
        var actual = BigInteger.valueOf(targets);
        var upper = bounds.upper();
        boolean over = upper instanceof CardinalityUpper.Finite maximum && actual.compareTo(maximum.value()) > 0;
        boolean satisfiedMinimum = actual.compareTo(bounds.lower()) >= 0;
        if (gap.isPresent() && !over && !(satisfiedMinimum && upper instanceof CardinalityUpper.Unbounded)) {
            relationGap(type, declaration, location, gap.orElseThrow());
            return;
        }
        count(checked, type, declaration.id(), CARDINALITY);
        if (over || !satisfiedMinimum) {
            diagnostic(CARDINALITY_VIOLATION, location, declaration,
                    List.of(actual.toString(), bounds.lower().toString(),
                            upper instanceof CardinalityUpper.Finite maximum ? maximum.value().toString() : "*"));
        }
    }

    void relationFinding(SymbolRef type, Symbol declaration, Supplier<DataLocation> location,
                         Optional<ValidationCode> violation, boolean complete, List<String> arguments) {
        if (violation.isPresent()) {
            diagnostic(violation.orElseThrow(), location, declaration, arguments);
        }
        if (complete || violation.isPresent()) {
            count(checked, type, declaration.id(), CARDINALITY);
        } else {
            relationGap(type, declaration, location, "incomplete ordering or missing position");
        }
    }

    void relationGap(SymbolRef type, Symbol declaration, Supplier<DataLocation> location, String reason) {
        var counter = count(missingRuntime, type, declaration.id(), CARDINALITY);
        if (counter.value == 1) {
            String rule = declaration.name().value();
            if (declaration instanceof RoleSymbol role) {
                var association = plan.symbol(role.header().owner().orElseThrow()).orElseThrow();
                rule = association.name().value() + "." + rule;
            }
            counter.gap = new ValidationCoverage.RelationGap(rule, location.get(), reason);
        }
    }

    void datasetViolation(Symbol declaration, ValidationCode code, DataLocation data, List<String> arguments) {
        diagnostic(code, data, ruleLocation(plan.ref(declaration.id()), declaration.origin()), arguments);
    }

    void datasetViolation(Symbol declaration, ValidationCode code, DataLocation data,
                          List<String> arguments, DataLocation related) {
        diagnostic(code, data, ruleLocation(plan.ref(declaration.id()), declaration.origin()),
                arguments, Optional.of(related));
    }

    void constraintViolation(ConstraintSymbol declaration, ValidationCode code, DataLocation data,
                             List<String> arguments, Optional<GeometryEvidence> geometryEvidence) {
        constraintViolation(declaration, code, () -> data, arguments, geometryEvidence);
    }

    private void constraintViolation(ConstraintSymbol declaration, ValidationCode code, Supplier<DataLocation> location,
                                     List<String> arguments, Optional<GeometryEvidence> geometryEvidence) {
        var category = declaration.header().metaAttributes().values().get("category");
        var severity = (code == ValidationCode.SET_CONSTRAINT_FALSE || code == ValidationCode.MANDATORY_CONSTRAINT_FALSE
                || code == ValidationCode.DATASET_UNIQUE_DUPLICATE)
                && category != null && category.text().equals("warning")
                ? Severity.WARNING : Severity.ERROR;
        if (needsDiagnostic(severity)) {
            emit(new ValidationDiagnostic(code, severity, location.get(), ruleLocation(plan.ref(declaration.id()), declaration.origin()),
                    arguments, Optional.empty(), geometryEvidence));
        }
    }

    void identityConflict(SymbolRef type, DataLocation data, List<String> origins, DataLocation related) {
        var declaration = plan.symbol(type.symbol()).orElseThrow();
        diagnostic(AMBIGUOUS_OBJECT_IDENTITY, data,
                ruleLocation(type, declaration.origin()), origins, Optional.of(related));
    }

    /** Evaluates the location synchronously while the occurrence's path is current. */
    void referenceResult(TransferObject object, Symbol slot, Supplier<DataLocation> location, ReferenceResolver.Result result) {
        if (result == ReferenceResolver.Missing.OPEN) {
            count(missingRuntime, object.type(), slot.id(), REFERENTIAL_INTEGRITY);
            return;
        }
        count(checked, object.type(), slot.id(), REFERENTIAL_INTEGRITY);
        ValidationCode code;
        List<String> arguments;
        switch (result) {
            case ReferenceResolver.Found ignored -> { return; }
            case ReferenceResolver.Missing ignored -> {
                code = REFERENCE_TARGET_MISSING;
                arguments = List.of();
            }
            case ReferenceResolver.InvalidTarget invalid -> {
                code = invalid.reason() == ReferenceResolver.Reason.TYPE ? REFERENCE_TARGET_TYPE : REFERENCE_TARGET_BASKET;
                var ordinal = Long.toString(invalid.target().ordinal());
                arguments = invalid.reason() == ReferenceResolver.Reason.MISSING_TARGET_BID
                        ? List.of(ordinal, ValidationDiagnostic.MISSING_TARGET_BID)
                        : List.of(ordinal);
            }
            case ReferenceResolver.Ambiguous ambiguous -> {
                code = AMBIGUOUS_OBJECT_IDENTITY;
                arguments = List.of(Long.toString(ambiguous.first().ordinal()), Long.toString(ambiguous.second().ordinal()));
            }
        }
        diagnostic(code, location, slot, arguments);
    }

    DatasetValidationSession.Findings findings() {
        return new DatasetValidationSession.Findings(violations, diagnostics, examples);
    }

    private ValidationReport completedReport(List<DatasetRuleCoverage> datasetCoverage, Optional<DatasetScope> scope) {
        var report = new ValidationReport(violations == 0 ? PASSED_CHECKED_SCOPE : FAILED_CHECKED_SCOPE,
                baskets, objects, violations, diagnostics, examples,
                new ValidationCoverage(counts(checked), plan.uncheckedRules(), counts(incomplete),
                        counts(missingRuntime), counts(unsupported),
                        unavailableFamilies(),
                        constraintCounts(), datasetCoverage), scope);
        clear();
        state = State.FINISHED;
        return report;
    }

    private List<ValidationCoverage.RuleFamily> unavailableFamilies() {
        var families = new ArrayList<ValidationCoverage.RuleFamily>();
        if (plan.profile() == ValidationProfile.LOCAL_ONLY) {
            families.add(REFERENTIAL_INTEGRITY);
        }
        if (plan.bindings().geometry().isEmpty()) {
            families.add(TOPOLOGY);
        }
        return families;
    }

    void recordViewGeometry(ViewRow row, AttributeSymbol attribute, EvaluationResult result, Runnable visit) {
        if (!(plan.effectiveType(attribute.declaredType()).orElse(null) instanceof GeometryType type)) {
            return;
        }
        var owner = plan.ref(row.view());
        if (!(result instanceof EvaluationResult.Known known && known.value() instanceof TransferGeometry value)) {
            if (!(result instanceof EvaluationResult.UndefinedByData)) {
                count(result instanceof EvaluationResult.Unsupported ? unsupported : missingRuntime, owner, attribute.id(), TOPOLOGY);
            }
            return;
        }
        var origin = row.origins().getFirst();
        var location = origin.location(ValuePath.steps(new ValuePath(row.inspectionPath(),
                new DataLocation.Slot(plan.ref(attribute.id())))));
        var context = BasketContext.of(origin.basket(), plan);
        var contexts = row.origins().stream().map(other -> BasketContext.of(other.basket(), plan)).toList();
        checkTopology(type, value, location, attribute, owner, attribute.id(),
                row.origins().stream().anyMatch(DatasetRuleContext.Occurrence::partial), id -> {
                    var coordinate = effectiveCoordinate(id, context);
                    return contexts.stream().allMatch(other -> Objects.equals(coordinate, effectiveCoordinate(id, other)))
                            ? coordinate : null;
                }, visit);
    }

    /** Releases session state. Repeated close calls are harmless. */
    @Override
    public void close() {
        clear();
        state = State.CLOSED;
    }

    private void inspectObject(TransferEvent.ObjectEvent event, CancellationToken cancellation, boolean prepared) {
        if (prepared || !options.numericRounding()) {
            inspect(event, cancellation, !prepared, false);
        } else {
            var rounded = NumericRounding.prepareLocal(event, plan, basket, cancellation);
            inspect(rounded.event(), cancellation, false, rounded.malformed());
        }
        objects = Math.incrementExact(objects);
    }

    private void inspect(TransferEvent.ObjectEvent event, CancellationToken cancellation,
                         boolean findMalformed, boolean malformed) {
        var object = event.object();
        if (!object.identity().currentBasket().equals(basket.start().id())) {
            throw new ValidationStreamException("Object does not belong to the active basket");
        }
        var objectPlan = plan.object(object.type());
        if (objectPlan == null || !objectPlan.descriptor().transferable()) {
            throw new ValidationStreamException("Object type does not belong to the validation plan");
        }
        checkObjectIdentity(object, objectPlan);
        if (malformed || findMalformed && containsMalformed(object.data().values().values().iterator(), cancellation)) {
            reportMalformedValues(object, source, Optional.empty(), cancellation);
        }
        var objectContext = new ObjectContext(cancellation, false);
        var stack = new ArrayDeque<Iterator<PendingValue>>();
        stack.push(fields(objectPlan, object.data(), null, List.of()).iterator());
        boolean delete = event.operation().orElse(null) == TransferEvent.Operation.DELETE;
        boolean partial = event.consistency() == TransferEvent.Consistency.INCOMPLETE
                || basket.start().consistency() == TransferEvent.Consistency.INCOMPLETE;
        for (var entry : object.data().values().entrySet()) {
            var value = entry.getValue();
            if (!(value instanceof TransferValue.Structured || bareLinkRules && value instanceof TransferValue.Reference)
                    || !(plan.symbol(entry.getKey().symbol()).orElse(null) instanceof RoleSymbol)) {
                continue;
            }
            var payload = value instanceof TransferValue.Structured structured ? structured
                    : relations.barePayload(objectPlan.descriptor(), entry.getKey(), (TransferValue.Reference) value,
                            basket.start()).orElse(null);
            if (payload == null) {
                continue;
            }
            var association = plan.object(payload.type());
            if (association != null && association.descriptor().kind() == SymbolKind.ASSOCIATION) {
                objectContext.checkCancellation();
                var path = new ValuePath(null, new DataLocation.Slot(entry.getKey()));
                checkObjectConstraints(object, association, payload, path, delete, partial, basket, objectContext);
                stack.push(fields(association, payload, path, List.of(object.data())).iterator());
            }
        }
        while (!stack.isEmpty()) {
            cancellation.throwIfCancellationRequested();
            var iterator = stack.peek();
            if (!iterator.hasNext()) {
                stack.pop();
                continue;
            }
            objectContext.checkCancellation();
            var pending = iterator.next();
            var children = check(object, pending, delete, partial, objectContext);
            if (children.isPresent()) {
                stack.push(children.orElseThrow());
            }
        }
        checkRoles(object, objectPlan, delete || partial, objectContext);
        checkObjectConstraints(object, objectPlan, object.data(), null, delete, partial, basket, objectContext);
    }

    private void checkRoles(TransferObject object, ObjectValidationPlan objectPlan, boolean incomplete, ObjectContext objectContext) {
        for (var slot : objectPlan.descriptor().slots()) {
            if (!(slot instanceof RoleSlot role)) {
                continue;
            }
            objectContext.checkCancellation();
            var value = object.value(role.symbol());
            if (value.isEmpty() || value.orElseThrow() == TransferValue.Undefined.INSTANCE) {
                // INTERLIS 2.4 §3.7.1 requires each end of a supplied link.
                // Role cardinality counts links per participant.
                if (!incomplete && (objectPlan.descriptor().kind() == SymbolKind.ASSOCIATION
                        || plan.transferPlan().model(objectPlan.descriptor().model()).orElseThrow()
                                .languageVersion() == guru.interlis.model.LanguageVersion.ILI23)) {
                    count(checked, object.type(), role.symbol().symbol(), DEFINED_VALUE);
                    violation(object, new ValuePath(null, new DataLocation.Slot(role.symbol())), role.role(),
                            value.isEmpty() ? REQUIRED_VALUE_MISSING : REQUIRED_VALUE_UNDEFINED, List.of());
                }
                continue;
            }
            var supplied = value.orElseThrow();
            if (supplied instanceof TransferValue.Malformed) {
                count(this.incomplete, object.type(), role.symbol().symbol(), REFERENTIAL_INTEGRITY);
                continue;
            }
            count(checked, object.type(), role.symbol().symbol(), VALUE_FAMILY);
            if (!(supplied instanceof TransferValue.Reference)) {
                violation(object, new ValuePath(null, new DataLocation.Slot(role.symbol())), role.role(), TYPE_MISMATCH,
                        List.of("REFERENCE", supplied.getClass().getSimpleName()));
            }
        }
    }

    private Stream<PendingValue> fields(ObjectValidationPlan object, TransferValue.Structured value,
                                        ValuePath parent, List<TransferValue.Structured> ancestors) {
        return object.fields().stream().map(field -> new PendingValue(object.descriptor().symbol(), field, 0,
                value.value(field.slot().symbol()), value, parent, ancestors, true));
    }

    private Stream<PendingValue> structureFields(TransferObject object, PendingValue pending,
                                                  ObjectValidationPlan child, TransferValue.Structured data,
                                                  ValuePath path, boolean partial, BasketContext context,
                                                  ObjectContext objectContext) {
        checkObjectConstraints(object, child, data, path, false, partial, context, objectContext);
        var ancestors = new ArrayList<>(pending.ancestors());
        ancestors.add(pending.container());
        return fields(child, data, path, List.copyOf(ancestors));
    }

    private Optional<Iterator<PendingValue>> check(TransferObject object, PendingValue pending, boolean delete,
                                                   boolean partial, ObjectContext objectContext) {
        var field = pending.field();
        var rules = field.values().get(pending.depth());
        var children = checkValue(object, pending, delete, partial, basket, objectContext);
        if (pending.depth() != 0 || !field.derived() || delete
                || plan.profile() == ValidationProfile.DATASET && plan.derivedNeedsDataset(field.slot().symbol().symbol())) {
            return children;
        }
        var path = pending.path();
        var frame = new EvaluationFrame(plan, pending.container(), partial, objectContext::checkCancellation,
                java.util.OptionalLong.empty(), objectContext.cancellation).withParents(pending.ancestors())
                .withLocalGeometry(location(object, ValuePath.steps(path.parent())), basket.domains());
        var result = DerivedValueResolver.resolve(field.slot().attribute(), frame);
        var computed = checkDerivation(pending, result, effectiveType(rules, basket), partial,
                location(object, ValuePath.steps(path)));
        return pending.value().isPresent() ? children
                : checkComputed(object, pending, computed, partial, basket, objectContext);
    }

    private Optional<Iterator<PendingValue>> checkComputed(TransferObject object, PendingValue pending,
                                                           Optional<TransferValue> computed, boolean partial,
                                                           BasketContext context, ObjectContext objectContext) {
        if (computed.isEmpty()) {
            return Optional.empty();
        }
        var value = pending.withValue(computed);
        return checkValue(object, value, false, partial, context, objectContext);
    }

    private Optional<Iterator<PendingValue>> checkValue(TransferObject object, PendingValue pending, boolean delete,
                                                        boolean partial, BasketContext context, ObjectContext objectContext) {
        var field = pending.field();
        var rules = field.values().get(pending.depth());
        var value = pending.value();
        var actual = value.orElse(TransferValue.Undefined.INSTANCE);
        int textLength = rules.type().kind() == TypeKind.TEXT && actual instanceof TransferValue.Text text
                ? ScalarRules.textLength(text.value()) : -1;
        boolean undefined = actual == TransferValue.Undefined.INSTANCE || textLength == 0;
        boolean uncertain = value.isEmpty() && (delete || partial
                && (field.derived() || rules.type().kind() == TypeKind.GEOMETRY));
        if (rules.required()) {
            count(uncertain ? incomplete : checked, pending, DEFINED_VALUE);
            if (undefined && !uncertain) {
                violation(object, pending, rules.requiredDeclaration().orElseThrow(),
                        value.isEmpty() ? REQUIRED_VALUE_MISSING : REQUIRED_VALUE_UNDEFINED, List.of());
                return Optional.empty();
            }
        }
        if (undefined) {
            if (rules.type() instanceof CollectionType collection) {
                if (uncertain) {
                    count(incomplete, pending, CARDINALITY);
                } else {
                    cardinality(object, pending, collection, 0);
                }
            }
            return Optional.empty();
        }
        var concreteDomain = rules.genericDomain().map(context.domains()::get);
        var type = rules.genericDomain().isPresent() ? concreteDomain.flatMap(plan::domainType) : Optional.of(rules.type());
        if (type.isEmpty()) {
            count(missingRuntime, pending, GEOMETRY_VALUES);
        }
        var effective = type.orElse(rules.type());
        boolean damagedGeometry = actual instanceof InvalidGeometry
                && (effective instanceof CoordinateType || effective instanceof GeometryType);
        boolean malformed = actual instanceof TransferValue.Malformed && !damagedGeometry;
        if (malformed) {
            count(incomplete, pending, switch (effective.kind()) {
                case REFERENCE -> REFERENTIAL_INTEGRITY;
                case COLLECTION -> CARDINALITY;
                case OID -> IDENTITY;
                case NUMERIC, ENUMERATION, ALIGNMENT, FORMATTED, TEXT, CLASS_VALUE, ATTRIBUTE_PATH -> VALUE_RANGE;
                default -> VALUE_FAMILY;
            });
        } else if (!damagedGeometry) {
            switch (ValueFamilies.match(effective, actual)) {
                case UNSUPPORTED -> {
                    count(unsupported, pending, VALUE_FAMILY);
                    return Optional.empty();
                }
                case NO -> {
                    count(checked, pending, VALUE_FAMILY);
                    violation(object, pending, field.slot().attribute(), TYPE_MISMATCH,
                            List.of(effective.kind().name(), actual.getClass().getSimpleName()));
                    return Optional.empty();
                }
                case YES -> count(checked, pending, VALUE_FAMILY);
            }
        }
        if (type.isPresent()) {
            concreteDomain.ifPresent(domain -> {
                for (var declaration : rules.concreteUnsupported().getOrDefault(domain, List.of())) {
                    objectContext.checkCancellation();
                    countConstraint(pending.owner(), Optional.of(field.slot().symbol()), declaration,
                            ConstraintStatus.UNSUPPORTED_EXPRESSION);
                }
            });
            for (var declaration : rules.constraints(concreteDomain)) {
                if (declaration.definition() instanceof DomainConstraint domain) {
                    checkConstraint(object, pending.owner(), Optional.of(field.slot().symbol()), declaration,
                            domain.condition(), actual, pending.path(), false, partial, context, objectContext);
                }
            }
        }
        if (malformed) {
            return Optional.empty();
        }
        if (actual instanceof TransferGeometry || damagedGeometry) {
            var path = pending.path();
            geometry(object, pending, path, effective, actual, partial, type.isPresent(), context, objectContext);
            if (effective instanceof GeometryType curve && (actual instanceof InvalidGeometry
                    || GeometryRules.accepts(curve, (TransferGeometry) actual, partial))) {
                var roots = curve.lineAttributes().stream().toList();
                return Optional.of(GeometryRules.lineAttributes(actual, path,
                        objectContext.cancellation::throwIfCancellationRequested).flatMap(line -> {
                    var data = line.value();
                    var child = plan.object(data.type());
                    count(checked, pending, STRUCTURE);
                    if (child == null || roots.isEmpty() || !plan.assignable(roots, child)) {
                        violation(object, line.path(), field.slot().attribute(), STRUCTURE_TYPE_MISMATCH, List.of());
                        return Stream.empty();
                    }
                    if (objectContext.isDeferredDerivation()) {
                        recordUncheckedDerivedLineRules(data.type(), context, objectContext);
                    }
                    return structureFields(object, pending, child, data, line.path(), partial, context, objectContext);
                }).iterator());
            }
            return Optional.empty();
        }
        if (effective instanceof OidType oid && actual instanceof TransferValue.Oid valueOid) {
            boolean applied = OidRules.check(plan, oid, valueOid.lexeme(), (code, arguments) ->
                    violation(object, pending, field.slot().attribute(), code, arguments));
            count(applied ? checked : unsupported, pending, IDENTITY);
            return Optional.empty();
        }
        if (actual instanceof TransferValue.ClassName || actual instanceof TransferValue.AttributePath) {
            var result = ModelValueRules.check(plan, effective, actual);
            if (result == ModelValueRules.Result.UNKNOWN) {
                count(missingRuntime, pending, VALUE_RANGE);
            } else {
                count(checked, pending, VALUE_RANGE);
                if (result == ModelValueRules.Result.INVALID) {
                    violation(object, pending, field.slot().attribute(), MODEL_VALUE_NOT_ALLOWED, List.of());
                }
            }
            return Optional.empty();
        }
        var attribute = field.slot().attribute();
        var coverage = ScalarRules.check(plan, objectContext::checkCancellation, rules, actual, textLength,
                attribute.languageVersion(), field.charset(), options.strictCharset(), (code, arguments) -> {
                    var severity = code == TEXT_CHARACTER_OUTSIDE_REPERTOIRE && attribute.languageVersion() == LanguageVersion.ILI24
                            ? Severity.INFO : Severity.ERROR;
                    if (needsDiagnostic(severity)) {
                        emitDiagnostic(object, pending.path(), attribute, code, arguments, severity);
                    }
                });
        if (coverage != ScalarRules.Coverage.NOT_APPLICABLE) {
            count(coverage == ScalarRules.Coverage.CHECKED ? checked : unsupported, pending, VALUE_RANGE);
        }
        if (rules.type() instanceof CollectionType collection && actual instanceof TransferValue.Repeated repeated) {
            if (collection.collectionKind() != repeated.kind()) {
                violation(object, pending, field.slot().attribute(), TYPE_MISMATCH,
                        List.of(collection.collectionKind().name(), repeated.kind().name()));
                return Optional.empty();
            }
            cardinality(object, pending, collection, repeated.values().size());
            var path = pending.path();
            return Optional.of(java.util.stream.IntStream.range(0, repeated.values().size()).mapToObj(index ->
                    new PendingValue(pending.owner(), field, pending.depth() + 1,
                            Optional.of(repeated.values().get(index)), pending.container(),
                            new ValuePath(path, new DataLocation.Index(index + 1)), pending.ancestors())).iterator());
        }
        if (rules.type() instanceof StructureValueType structure && actual instanceof TransferValue.Structured data) {
            count(checked, pending, STRUCTURE);
            var child = plan.object(data.type());
            if (child == null || !plan.assignable(structure, child)) {
                violation(object, pending, field.slot().attribute(), STRUCTURE_TYPE_MISMATCH, List.of());
            } else {
                return Optional.of(structureFields(object, pending, child, data, pending.path(), partial, context, objectContext)
                        .iterator());
            }
        }
        return Optional.empty();
    }

    private void recordUncheckedDerivedLineRules(SymbolRef type, BasketContext context, ObjectContext objectContext) {
        for (var rule : plan.uncheckedRules()) {
            objectContext.cancellation.throwIfCancellationRequested();
            if (rule.reason() == UncheckedRuleInfo.Reason.OUT_OF_SCOPE_GLOBAL && rule.slot().isEmpty()
                    && rule.objectType().equals(type)
                    && plan.symbol(rule.constraint().symbol()).orElse(null) instanceof ConstraintSymbol declaration
                    && ruleApplies(plan, declaration, context.topicScope())) {
                countConstraint(uncheckedDerivedLineRules, type, null, declaration.id(), ConstraintStatus.UNSUPPORTED_VALUE);
            }
        }
    }

    private void checkObjectConstraints(TransferObject root, ObjectValidationPlan objectPlan,
                                        TransferValue.Structured current, ValuePath path,
                                        boolean incomplete, boolean partial, BasketContext context, ObjectContext objectContext) {
        for (var declaration : objectPlan.constraints()) {
            if (!ruleApplies(plan, declaration, context.topicScope())) {
                continue;
            }
            if (declaration.definition() instanceof MandatoryConstraint mandatory) {
                checkConstraint(root, objectPlan.descriptor().symbol(), Optional.empty(), declaration,
                        mandatory.condition(), current, path, incomplete, partial, context, objectContext);
            } else if (declaration.definition() instanceof UniquenessConstraint unique) {
                var status = incomplete ? ConstraintStatus.INCOMPLETE_CONTEXT
                        : LocalUnique.check(unique, plan, current, path, partial, objectContext::checkCancellation,
                                (first, duplicate) -> violation(root, duplicate, declaration, LOCAL_UNIQUE_DUPLICATE,
                                        List.of(indices(first), indices(duplicate))));
                countConstraint(objectPlan.descriptor().symbol(), Optional.empty(), declaration, status);
            }
        }
    }

    static boolean ruleApplies(ValidationPlan plan, ConstraintSymbol declaration, Set<SymbolId> activeTopics) {
        return declaration.target().isEmpty() || declaration.header().owner()
                .filter(id -> plan.symbol(id).orElse(null) instanceof TopicSymbol)
                .filter(id -> !activeTopics.contains(id)).isEmpty();
    }

    private void checkConstraint(TransferObject root, SymbolRef owner, Optional<SymbolRef> slot,
                                 ConstraintSymbol declaration, ExpressionId expression, TransferValue current,
                                 ValuePath path, boolean incomplete, boolean partial, BasketContext context, ObjectContext objectContext) {
        if (incomplete) {
            countConstraint(owner, slot, declaration, ConstraintStatus.INCOMPLETE_CONTEXT);
            return;
        }
        if (plan.profile() == ValidationProfile.DATASET && plan.requiresDataset(plan.expression(expression))) {
            return;
        }
        var result = plan.expression(expression).evaluate(new EvaluationFrame(plan, current, partial, objectContext::checkCancellation,
                java.util.OptionalLong.empty(), objectContext.cancellation)
                .withLocalGeometry(location(root, ValuePath.steps(path)), context.domains()));
        recordConstraint(root, owner, slot, declaration, path, result, null);
    }

    private TypeDescriptor effectiveType(ObjectValidationPlan.ValueRules rules, BasketContext context) {
        return rules.genericDomain().map(context.domains()::get).flatMap(plan::domainType).orElse(rules.type());
    }

    private Optional<TransferValue> checkDerivation(PendingValue pending, EvaluationResult result,
                                                    TypeDescriptor type, boolean partial, DataLocation location) {
        var slot = pending.field().slot();
        var rules = pending.field().values().getFirst();
        var supplied = pending.value();
        if (supplied.orElse(null) instanceof TransferValue.Malformed) {
            count(incomplete, pending, VALUE_RANGE);
            return Optional.empty();
        }
        var computed = switch (result) {
            case EvaluationResult.Known known -> known.value();
            case EvaluationResult.KnownNumber number -> number.value().asValue();
            case EvaluationResult.UndefinedByData ignored -> TransferValue.Undefined.INSTANCE;
            case EvaluationResult.BlockedByViolation ignored -> {
                count(incomplete, pending, VALUE_RANGE);
                yield null;
            }
            case EvaluationResult.Unsupported _, EvaluationResult.KnownObjects _ -> {
                count(unsupported, pending, VALUE_RANGE);
                yield null;
            }
            case EvaluationResult.MissingContext ignored -> {
                count(missingRuntime, pending, VALUE_RANGE);
                yield null;
            }
        };
        if (computed == null) {
            return Optional.empty();
        }
        boolean undefined = isUndefined(computed, type);
        if (undefined && partial) {
            count(incomplete, pending, VALUE_RANGE);
            return Optional.empty();
        }
        if (undefined && rules.required()) {
            // A missing or undefined supplied value already has its own presence finding.
            if (supplied.filter(value -> !isUndefined(value, type)).isPresent()) {
                datasetViolation(rules.requiredDeclaration().orElseThrow(), REQUIRED_VALUE_UNDEFINED, location, List.of());
            }
        } else if (supplied.filter(value -> isUndefined(value, type)
                        ? !rules.required() && !undefined
                        : ValueFamilies.match(type, value) == ValueFamilies.Match.YES
                                && (undefined || !DerivedValueResolver.matches(result, value, type))).isPresent()) {
            datasetViolation(slot.attribute(), DERIVED_VALUE_MISMATCH, location, List.of());
        }
        return undefined ? Optional.empty() : Optional.of(computed);
    }

    private static boolean isUndefined(TransferValue value, TypeDescriptor type) {
        return value == TransferValue.Undefined.INSTANCE
                || type.kind() == TypeKind.TEXT && value instanceof TransferValue.Text text && text.value().isEmpty();
    }

    Optional<TransferValue> checkDeferredDerivation(DatasetRuleContext.Occurrence occurrence,
                                                    ObjectValidationPlan.FieldRule field, EvaluationResult result,
                                                    BasketContext context, TransferValue.Structured current,
                                                    ValuePath path, EvaluationFrame frame) {
        var pending = new PendingValue(current.type(), field, 0, current.value(field.slot().symbol()), current, path, frame.parents());
        var computed = checkDerivation(pending, result, effectiveType(field.values().getFirst(), context),
                occurrence.partial(), occurrence.location(ValuePath.steps(path)));
        if (pending.value().isPresent() || computed.isEmpty()) {
            return Optional.empty();
        }
        var objectContext = new ObjectContext(frame.cancellation(), true);
        var stack = new ArrayDeque<Iterator<PendingValue>>();
        checkComputed(occurrence.object(), pending, computed, occurrence.partial(), context, objectContext)
                .ifPresent(stack::push);
        while (!stack.isEmpty()) {
            var iterator = stack.peek();
            if (iterator.hasNext()) {
                objectContext.checkCancellation();
                checkValue(occurrence.object(), iterator.next(), false, occurrence.partial(), context, objectContext)
                        .ifPresent(stack::push);
            } else {
                stack.pop();
            }
        }
        return computed;
    }

    void recordUnavailableView(ViewPlan view) {
        for (var constraint : view.constraints()) {
            countConstraint(plan.ref(view.view().id()), Optional.empty(), constraint,
                    ConstraintStatus.UNSUPPORTED_EXPRESSION);
        }
    }

    void recordViewUnique(ViewRow row, ConstraintSymbol declaration, ConstraintStatus status) {
        countConstraint(plan.ref(row.view()), Optional.empty(), declaration, status);
    }

    void recordViewSet(ViewPlan view, ConstraintSymbol rule, EvaluationResult result, long count) {
        var owner = plan.ref(view.view().id());
        var location = new DataLocation(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(owner), List.of());
        if (result instanceof EvaluationResult.Known known && known.value() instanceof TransferValue.BooleanValue value) {
            if (!value.value()) constraintViolation(rule, ValidationCode.SET_CONSTRAINT_FALSE, location,
                    List.of(Long.toString(count)), known.geometryEvidence());
            countConstraint(owner, Optional.empty(), rule, ConstraintStatus.CHECKED);
        } else {
            var status = switch (result) {
                case EvaluationResult.BlockedByViolation _ -> ConstraintStatus.INCOMPLETE_CONTEXT;
                case EvaluationResult.MissingContext _ -> ConstraintStatus.MISSING_RUNTIME_CONTEXT;
                default -> ConstraintStatus.UNSUPPORTED_VALUE;
            };
            countConstraint(owner, Optional.empty(), rule, status);
        }
    }

    void recordViewConstraint(ViewRow row, ConstraintSymbol declaration, EvaluationResult result) {
        var origin = row.origins().getFirst();
        recordConstraint(origin.object(), plan.ref(row.view()), Optional.empty(), declaration, row.inspectionPath(), result, origin);
    }

    void recordDatasetConstraint(DatasetRuleContext.Occurrence occurrence, SymbolRef owner,
                                 Optional<SymbolRef> slot, ConstraintSymbol declaration,
                                 ValuePath path, EvaluationResult result) {
        recordConstraint(occurrence.object(), owner, slot, declaration, path, result, occurrence);
    }

    private void recordConstraint(TransferObject root, SymbolRef owner, Optional<SymbolRef> slot,
                                  ConstraintSymbol declaration, ValuePath path, EvaluationResult result,
                                  DatasetRuleContext.Occurrence occurrence) {
        var status = switch (result) {
            case EvaluationResult.Known known when known.value() instanceof TransferValue.BooleanValue value -> {
                if (!value.value()) {
                    var code = declaration.definition() instanceof DomainConstraint
                            ? DOMAIN_CONSTRAINT_FALSE : MANDATORY_CONSTRAINT_FALSE;
                    constraintViolation(declaration, code, () -> {
                        var steps = ValuePath.steps(path);
                        return occurrence == null ? location(root, steps) : occurrence.location(steps);
                    }, List.of(), known.geometryEvidence());
                }
                yield ConstraintStatus.CHECKED;
            }
            case EvaluationResult.UndefinedByData undefined -> {
                if (declaration.definition() instanceof MandatoryConstraint
                        && (declaration.languageVersion() == LanguageVersion.ILI24 || undefined.comparison())) {
                    yield ConstraintStatus.UNDEFINED_BY_DATA;
                }
                yield ConstraintStatus.UNSUPPORTED_VALUE;
            }
            case EvaluationResult.BlockedByViolation _ -> ConstraintStatus.INCOMPLETE_CONTEXT;
            case EvaluationResult.MissingContext _ -> ConstraintStatus.MISSING_RUNTIME_CONTEXT;
            case EvaluationResult.Unsupported _, EvaluationResult.Known _, EvaluationResult.KnownNumber _, EvaluationResult.KnownObjects _ -> ConstraintStatus.UNSUPPORTED_VALUE;
        };
        countConstraint(owner, slot, declaration, status);
    }

    private void countConstraint(SymbolRef owner, Optional<SymbolRef> slot, ConstraintSymbol rule, ConstraintStatus status) {
        var field = slot.orElse(null);
        countConstraint(constraints, owner, field == null ? null : field.symbol(), rule.id(), status);
    }

    private void countConstraint(Map<ConstraintKey, Counter> counts, SymbolRef owner, SymbolId slot,
                                 SymbolId declaration, ConstraintStatus status) {
        constraintLookup.set(owner, slot, declaration, status);
        var counter = counts.get(constraintLookup);
        if (counter == null) {
            counter = new Counter();
            var key = new ConstraintKey();
            key.set(owner, slot, declaration, status);
            counts.put(key, counter);
        }
        counter.value = Math.incrementExact(counter.value);
    }

    private List<ValidationCoverage.ConstraintCount> constraintCounts() {
        return constraints.entrySet().stream().map(entry -> {
            var key = entry.getKey();
            var slot = key.slot == null ? Optional.<SymbolRef>empty() : Optional.of(plan.ref(key.slot));
            return new ValidationCoverage.ConstraintCount(key.owner, slot, plan.ref(key.declaration), key.status,
                    entry.getValue().value);
        }).toList();
    }

    private void geometry(TransferObject object, PendingValue pending, ValuePath basePath, TypeDescriptor type,
                          TransferValue supplied, boolean partial, boolean concrete, BasketContext context, ObjectContext objectContext) {
        final CoordinateType vertices;
        final List<String> forms;
        var value = supplied instanceof TransferGeometry geometry ? geometry : null;
        if (type instanceof CoordinateType coordinate) {
            if (value != null && coordinate.multiCoordinate() != (value instanceof TransferGeometry.MultiCoordinate)) {
                violation(object, pending, pending.field().slot().attribute(), TYPE_MISMATCH,
                        List.of(coordinate.multiCoordinate() ? "MULTICOORD" : "COORD", value.getClass().getSimpleName()));
                return;
            }
            vertices = concrete ? coordinate : null;
            forms = List.of();
        } else if (type instanceof GeometryType geometry) {
            if (value != null && !GeometryRules.accepts(geometry, value, partial)) {
                violation(object, pending, pending.field().slot().attribute(), TYPE_MISMATCH,
                        List.of(geometry.geometryKind().name(), value.getClass().getSimpleName()));
                return;
            }
            vertices = geometry.vertexDomain().map(id -> effectiveCoordinate(id, context)).orElse(null);
            forms = GeometryRules.forms(plan, geometry);
        } else {
            return;
        }
        long before = violations;
        var rules = new GeometryRules(vertices, forms, objectContext::checkCancellation, (code, suffix, arguments) -> {
            var path = geometryPath(basePath, suffix);
            violation(object, path, pending.field().slot().attribute(), code, arguments);
        }, plan.bindings().geometry().isPresent());
        if (supplied instanceof InvalidGeometry damage) {
            rules.check(damage);
            count(incomplete, pending, GEOMETRY_VALUES);
            if (type instanceof GeometryType geometry) {
                count(incomplete, pending, TOPOLOGY);
                for (var part : damage.parts()) {
                    objectContext.checkCancellation();
                    var fragment = part.value();
                    boolean segment = !part.path().isEmpty()
                            && part.path().getLast().kind() == InvalidGeometry.Kind.SEGMENT;
                    if (fragment instanceof TransferGeometry.Surface
                            || fragment instanceof TransferGeometry.Polyline && !part.path().isEmpty()
                            && (segment || part.path().getLast().kind() == InvalidGeometry.Kind.LINE)) {
                        checkTopology(geometry, (TransferGeometry) fragment,
                                location(object, ValuePath.steps(geometryPath(basePath, GeometryRules.path(part.path())))),
                                pending.field().slot().attribute(),
                                pending.owner(), pending.field().slot().symbol().symbol(),
                                partial, id -> effectiveCoordinate(id, context), objectContext::checkCancellation, segment);
                    }
                }
            }
            return;
        }
        if (rules.check(value)) {
            count(checked, pending, GEOMETRY_VALUES);
        } else if (concrete) {
            count(vertices == null ? missingRuntime : unsupported, pending, GEOMETRY_VALUES);
        }
        if (type instanceof GeometryType geometry) {
            if (before != violations || vertices == null || !GeometryRules.standardForms(forms)) {
                count(vertices == null ? missingRuntime : unsupported, pending, TOPOLOGY);
                return;
            }
            checkTopology(geometry, value, location(object, ValuePath.steps(basePath)),
                    pending.field().slot().attribute(), pending.owner(), pending.field().slot().symbol().symbol(),
                    partial, id -> effectiveCoordinate(id, context), objectContext::checkCancellation);
        }
    }

    private static ValuePath geometryPath(ValuePath path, List<DataLocation.GeometryComponent> suffix) {
        for (var step : suffix) {
            path = new ValuePath(path, step);
        }
        return path;
    }

    void geometryFinding(AttributeSymbol attribute, GeometryEngine.Finding finding) {
        if (!needsDiagnostic()) {
            return;
        }
        var evidence = finding.geometryEvidence();
        var data = evidence.map(GeometryEvidence::location).orElseGet(finding::diagnosticLocation);
        emit(new ValidationDiagnostic(finding.code(), Severity.ERROR, data,
                ruleLocation(plan.ref(attribute.id()), attribute.origin()), List.of(finding.detail()),
                finding.relatedData(), evidence));
    }

    private void checkTopology(GeometryType type, TransferGeometry value, DataLocation location, AttributeSymbol attribute,
                               SymbolRef owner, SymbolId slot, boolean partial, java.util.function.Function<SymbolId, CoordinateType> coordinates,
                               Runnable visit) {
        checkTopology(type, value, location, attribute, owner, slot, partial, coordinates, visit, false);
    }

    private void checkTopology(GeometryType type, TransferGeometry value, DataLocation location, AttributeSymbol attribute,
                               SymbolRef owner, SymbolId slot, boolean partial, java.util.function.Function<SymbolId, CoordinateType> coordinates,
                               Runnable visit, boolean independentSegment) {
        var engine = plan.bindings().geometry();
        if (engine.isEmpty() || !GeometryRules.standardForms(GeometryRules.forms(plan, type))) {
            count(unsupported, owner, slot, TOPOLOGY);
            return;
        }
        var input = GeometryParameters.input(value, type, location, attribute.languageVersion(), coordinates, partial);
        var findings = new Consumer<GeometryEngine.Finding>() {
            private boolean reported;

            @Override
            public void accept(GeometryEngine.Finding finding) {
                Objects.requireNonNull(finding, "finding");
                geometryFinding(attribute, independentSegment
                        ? new GeometryEngine.Finding(finding.location(), List.of(), finding.code(), finding.detail(),
                                finding.relatedLocations(), finding.witness()) : finding);
                reported = true;
            }
        };
        var check = engine.orElseThrow().checkValue(input, new GeometryEngine.Control(visit, findings));
        if (check == GeometryEngine.Check.INVALID && !findings.reported) {
            throw new ValidationStreamException("Geometry provider returned INVALID without a finding");
        }
        switch (check) {
            case VALID, INVALID -> count(checked, owner, slot, TOPOLOGY);
            case MISSING_PARAMETERS -> count(partial ? incomplete : missingRuntime, owner, slot, TOPOLOGY);
            case UNSUPPORTED, NUMERICALLY_UNDETERMINED -> count(unsupported, owner, slot, TOPOLOGY);
        }
    }

    private CoordinateType effectiveCoordinate(SymbolId id, BasketContext context) {
        return GeometryParameters.coordinate(plan, context, id);
    }

    private void checkBasketIdentity() {
        var event = basket.start();
        var data = new DataLocation(source, event.id(), Optional.empty(), Optional.empty(), Optional.empty(), List.of());
        var checkedDomains = new HashSet<SymbolId>();
        var bid = event.id().origin() == IdOrigin.SOURCE ? Optional.of(event.id().value()) : Optional.<String>empty();
        for (var topic : basket.topics()) {
            for (var rule : topic.oidRules()) {
                if (rule.basket() && rule.domain().filter(checkedDomains::add).isPresent()) {
                    identity(rule, topic.symbol(), event.stableOid(), bid, requiresStableOid(topic.model()), data);
                }
            }
        }
    }

    private void checkObjectIdentity(TransferObject object, ObjectValidationPlan objectPlan) {
        var descriptor = objectPlan.descriptor();
        var topic = basket.topics().getFirst();
        if (basket.topics().size() > 1 && !topic.objectTypes().contains(object.type())) {
            var candidates = basket.topics().stream().filter(active -> active.objectTypes().contains(object.type())).toList();
            topic = candidates.size() == 1 ? candidates.getFirst()
                    : descriptor.topic().flatMap(plan.transferPlan()::topic).orElse(topic);
        }
        var rule = plan.transferPlan().objectOidRule(descriptor, topic);
        var id = object.identity();
        if (rule.isPresent() && rule.orElseThrow().domain().isPresent()) {
            var data = location(object, List.of());
            boolean stableRequired = requiresStableOid(topic.model());
            var tid = id.tid().filter(value -> value.origin() == IdOrigin.SOURCE).map(TransferId::value);
            identity(rule.orElseThrow(), object.type(), id.oid().map(oid -> oid.value()), tid, stableRequired, data);
            if (id.tid().isEmpty() && (id.oid().isPresent() || !stableRequired)) {
                diagnostic(REQUIRED_TID_MISSING, data, ruleLocation(object.type(), rule.orElseThrow().origin()), List.of());
            }
        } else if (rule.isEmpty() && descriptor.modifiers().contains(Modifier.OID) && id.tid().isEmpty()) {
            var declaration = plan.symbol(object.type().symbol()).orElseThrow();
            diagnostic(REQUIRED_TID_MISSING, location(object, List.of()),
                    ruleLocation(object.type(), declaration.origin()), List.of());
        }
    }

    private boolean requiresStableOid(SymbolRef model) {
        return basket.start().kind() != TransferEvent.BasketKind.FULL
                || plan.transferPlan().model(model).orElseThrow().languageVersion()
                        != LanguageVersion.ILI23;
    }

    private void identity(OidRule rule, SymbolRef owner, Optional<String> stableOid,
                          Optional<String> transferId, boolean stableRequired, DataLocation data) {
        var domain = plan.ref(rule.domain().orElseThrow());
        var type = plan.domainType(domain.symbol()).orElse(null);
        if (type instanceof OidType oid && oid.isNoOid()) {
            return;
        }
        boolean local = stableOid.isEmpty() && !stableRequired;
        if (local && (transferId.isEmpty() || !(type instanceof OidType oid && oid.oidKind() == OidKind.UUID))) {
            return;
        }
        // A source ID can obey the model's UUID domain even when scoped to one transfer.
        var value = local ? transferId : stableOid;
        var location = ruleLocation(domain, rule.origin());
        if (value.isEmpty()) {
            count(checked, owner, domain.symbol(), IDENTITY);
            diagnostic(REQUIRED_OID_MISSING, data, location, List.of());
        } else if (type instanceof OidType oid
                && OidRules.check(plan, oid, value.orElseThrow(), local,
                    (code, arguments) -> diagnostic(code, data, location, arguments))) {
            count(checked, owner, domain.symbol(), IDENTITY);
        } else {
            count(unsupported, owner, domain.symbol(), IDENTITY);
        }
    }

    private void cardinality(TransferObject object, PendingValue pending, CollectionType collection, int size) {
        count(checked, pending, CARDINALITY);
        var bound = collection.cardinality();
        var actual = BigInteger.valueOf(size);
        if (actual.compareTo(bound.lower()) < 0
                || (bound.upper() instanceof CardinalityUpper.Finite upper && actual.compareTo(upper.value()) > 0)) {
            violation(object, pending, pending.field().slot().attribute(), CARDINALITY_VIOLATION,
                    List.of(Integer.toString(size), bound.lower().toString(),
                            bound.upper() instanceof CardinalityUpper.Finite upper ? upper.value().toString() : "*"));
        }
    }

    private void count(Map<SlotKey, Counter> counts, PendingValue pending, ValidationCoverage.RuleFamily family) {
        count(counts, pending.owner(), pending.field().slot().symbol().symbol(), family);
    }

    private Counter count(Map<SlotKey, Counter> counts, SymbolRef owner, SymbolId slot,
                       ValidationCoverage.RuleFamily family) {
        slotLookup.set(owner, slot, family);
        var counter = counts.get(slotLookup);
        if (counter == null) {
            counter = new Counter();
            var key = new SlotKey();
            key.set(owner, slot, family);
            counts.put(key, counter);
        }
        counter.value = Math.incrementExact(counter.value);
        return counter;
    }

    static boolean containsMalformed(TransferValue value, CancellationToken cancellation) {
        return containsMalformed(List.of(value).iterator(), cancellation);
    }

    private static boolean containsMalformed(Iterator<? extends TransferValue> roots, CancellationToken cancellation) {
        var pending = new ArrayDeque<Iterator<? extends TransferValue>>();
        pending.push(roots);
        while (!pending.isEmpty()) {
            cancellation.throwIfCancellationRequested();
            var iterator = pending.peek();
            if (!iterator.hasNext()) {
                pending.pop();
                continue;
            }
            var current = iterator.next();
            if (hasMalformedValue(current)) {
                return true;
            }
            var children = valueChildren(current, cancellation);
            if (children != null) pending.push(children);
        }
        return false;
    }

    static boolean hasMalformedValue(TransferValue value) {
        return value instanceof TransferValue.Malformed
                || value instanceof TransferValue.Reference ref && ref.invalidOrderPosition().isPresent();
    }

    /** Reports all malformed occurrences in raw value order. */
    void reportMalformedValues(TransferObject object, Optional<SourceId> inputSource, Optional<InputId> input,
                               CancellationToken cancellation) {
        var stack = new ArrayDeque<Iterator<LocatedValue>>();
        stack.push(List.of(new LocatedValue(object.data(), null)).iterator());
        while (!stack.isEmpty()) {
            cancellation.throwIfCancellationRequested();
            var iterator = stack.peek();
            if (!iterator.hasNext()) {
                stack.pop();
                continue;
            }
            var found = iterator.next();
            var path = found.path();
            switch (found.value()) {
                case TransferValue.Invalid invalid ->
                        reportMalformedValue(object, inputSource, input, path, null, invalid);
                case TransferValue.InvalidReference ref -> ref.components().forEach((component, invalid) ->
                        reportMalformedValue(object, inputSource, input, path, component, invalid));
                case TransferValue.Reference ref -> ref.invalidOrderPosition().ifPresent(invalid ->
                        reportMalformedValue(object, inputSource, input, path, "orderPosition", invalid));
                case InvalidGeometry damage -> stack.push(damage.parts().stream().map(part ->
                        new LocatedValue(part.value(), geometryPath(path, GeometryRules.path(part.path())))).iterator());
                case TransferValue.Structured structure -> stack.push(structure.values().entrySet().stream()
                        .map(entry -> new LocatedValue(entry.getValue(),
                                new ValuePath(path, new DataLocation.Slot(entry.getKey())))).iterator());
                case TransferValue.Repeated repeated -> stack.push(java.util.stream.IntStream.range(0, repeated.values().size())
                        .mapToObj(index -> new LocatedValue(repeated.values().get(index),
                                new ValuePath(path, new DataLocation.Index(index + 1)))).iterator());
                case TransferGeometry geometry -> stack.push(GeometryRules.lineAttributes(geometry, path,
                                cancellation::throwIfCancellationRequested)
                        .map(attributes -> new LocatedValue(attributes.value(), attributes.path())).iterator());
                default -> { }
            }
        }
    }

    private void reportMalformedValue(TransferObject object, Optional<SourceId> inputSource, Optional<InputId> input,
                                      ValuePath path, String component, TransferValue.Invalid invalid) {
        if (!needsDiagnostic()) {
            return;
        }
        var identity = object.identity();
        var data = new DataLocation(identity.source().or(() -> inputSource), Optional.of(identity.currentBasket()),
                identity.tid(), identity.oid(), Optional.of(object.type()), ValuePath.steps(path),
                Optional.of(new DataLocation.WireLocation(input, invalid.line(), invalid.column(),
                        Optional.ofNullable(component))));
        SymbolRef declaration = object.type();
        for (var at = path; at != null; at = at.parent()) {
            if (at.step() instanceof DataLocation.Slot slot) {
                declaration = slot.symbol();
                break;
            }
        }
        var symbol = plan.symbol(declaration.symbol()).orElseThrow();
        var lexeme = invalid.lexeme();
        if (lexeme.length() > 120) {
            lexeme = lexeme.substring(0, 120) + "…";
        }
        emit(new ValidationDiagnostic(MALFORMED_TRANSFER_VALUE, Severity.ERROR, data,
                ruleLocation(declaration, symbol.origin()), List.of(invalid.reason(), lexeme)));
    }

    private record LocatedValue(TransferValue value, ValuePath path) { }

    static Iterator<? extends TransferValue> valueChildren(TransferValue value, CancellationToken cancellation) {
        return switch (value) {
            case TransferValue.Structured structure -> structure.values().values().iterator();
            case TransferValue.Repeated repeated -> repeated.values().iterator();
            case TransferValue.InvalidReference ref -> ref.components().values().iterator();
            case TransferValue.Reference ref when ref.invalidOrderPosition().isPresent() ->
                    ref.invalidOrderPosition().stream().iterator();
            case InvalidGeometry damage -> damage.parts().stream().map(InvalidGeometry.Part::value).iterator();
            case TransferGeometry geometry -> GeometryRules.lineAttributes(geometry, null,
                            cancellation::throwIfCancellationRequested)
                    .map(GeometryRules.LineAttributes::value).iterator();
            default -> null;
        };
    }

    private void violation(TransferObject object, PendingValue pending, Symbol declaration,
                           ValidationCode code, List<String> arguments) {
        if (needsDiagnostic()) {
            emitDiagnostic(object, pending.path(), declaration, code, arguments, Severity.ERROR);
        }
    }

    private void violation(TransferObject object, ValuePath at, Symbol declaration,
                           ValidationCode code, List<String> arguments) {
        if (needsDiagnostic()) {
            emitDiagnostic(object, at, declaration, code, arguments, Severity.ERROR);
        }
    }

    private void emitDiagnostic(TransferObject object, ValuePath at, Symbol declaration,
                                ValidationCode code, List<String> arguments, Severity severity) {
        emit(new ValidationDiagnostic(code, severity, location(object, ValuePath.steps(at)),
                ruleLocation(plan.ref(declaration.id()), declaration.origin()), arguments));
    }

    private void diagnostic(ValidationCode code, Supplier<DataLocation> data, Symbol declaration, List<String> arguments) {
        if (needsDiagnostic()) {
            emit(new ValidationDiagnostic(code, Severity.ERROR, data.get(),
                    ruleLocation(plan.ref(declaration.id()), declaration.origin()), arguments));
        }
    }

    private void diagnostic(ValidationCode code, DataLocation data, RuleLocation rule, List<String> arguments) {
        diagnostic(code, data, rule, arguments, Optional.empty());
    }

    private void diagnostic(ValidationCode code, DataLocation data, RuleLocation rule, List<String> arguments,
                            Optional<DataLocation> related) {
        diagnostic(code, data, rule, arguments, related, Optional.empty());
    }

    private void diagnostic(ValidationCode code, DataLocation data, RuleLocation rule, List<String> arguments,
                            Optional<DataLocation> related, Optional<GeometryEvidence> geometryEvidence) {
        if (needsDiagnostic()) {
            emit(new ValidationDiagnostic(code, Severity.ERROR, data, rule, arguments, related,
                    geometryEvidence));
        }
    }

    private boolean needsDiagnostic() {
        return needsDiagnostic(Severity.ERROR);
    }

    private boolean needsDiagnostic(Severity severity) {
        diagnostics = Math.incrementExact(diagnostics);
        if (severity == Severity.ERROR) violations = Math.incrementExact(violations);
        return sink != null || examples.size() < options.maxDiagnosticExamples();
    }

    private void emit(ValidationDiagnostic diagnostic) {
        if (examples.size() < options.maxDiagnosticExamples()) examples.add(diagnostic);
        if (sink != null) sink.accept(diagnostic);
    }

    private DataLocation location(TransferObject object, List<DataLocation.Step> path) {
        var identity = object.identity();
        return new DataLocation(identity.source().or(() -> source), identity.currentBasket(),
                identity.tid(), identity.oid(), Optional.of(object.type()), path);
    }

    private static RuleLocation ruleLocation(SymbolRef declaration, Origin origin) {
        Optional<SourceRange> range = switch (origin) {
            case Origin.DeclaredOrigin declared -> Optional.of(declared.range());
            case Origin.OverlayOrigin overlay -> overlay.range();
            case Origin.SyntheticOrigin synthetic -> synthetic.range();
            case Origin.DerivedOrigin _, Origin.PredefinedOrigin _ -> Optional.empty();
        };
        return new RuleLocation(declaration, range);
    }

    private List<ValidationCoverage.RuleCount> counts(Map<SlotKey, Counter> counts) {
        return counts.entrySet().stream().map(entry -> {
            var key = entry.getKey();
            var count = entry.getValue();
            return new ValidationCoverage.RuleCount(key.owner, plan.ref(key.slot), key.family, count.value,
                    Optional.ofNullable(count.gap));
        }).toList();
    }

    private void require(State expected) {
        if (state != expected) {
            throw new ValidationStreamException("Expected " + expected + " but session is " + state);
        }
    }

    private void requireActive() {
        if (state == State.FINISHED || state == State.FAILED || state == State.CLOSED) {
            throw new ValidationStreamException("Session is " + state);
        }
    }

    private void clear() {
        clearContext();
        examples.clear();
    }

    private void clearContext() {
        basket = null;
        source = Optional.empty();
        checked.clear();
        incomplete.clear();
        missingRuntime.clear();
        unsupported.clear();
        constraints.clear();
        uncheckedDerivedLineRules.clear();
    }

    private static final class Counter {
        private long value;
        private ValidationCoverage.RelationGap gap;
    }

    private static final class SlotKey {
        private SymbolRef owner;
        private SymbolId slot;
        private ValidationCoverage.RuleFamily family;

        void set(SymbolRef owner, SymbolId slot, ValidationCoverage.RuleFamily family) {
            this.owner = owner;
            this.slot = slot;
            this.family = family;
        }

        @Override public int hashCode() {
            return 31 * (31 * owner.hashCode() + slot.hashCode()) + family.hashCode();
        }

        @Override public boolean equals(Object other) {
            return other instanceof SlotKey key && owner.equals(key.owner)
                    && slot.equals(key.slot) && family == key.family;
        }
    }

    private static final class ConstraintKey {
        private SymbolRef owner;
        private SymbolId slot;
        private SymbolId declaration;
        private ConstraintStatus status;

        void set(SymbolRef owner, SymbolId slot, SymbolId declaration, ConstraintStatus status) {
            this.owner = owner;
            this.slot = slot;
            this.declaration = declaration;
            this.status = status;
        }

        @Override public int hashCode() {
            int scope = 31 * owner.hashCode() + Objects.hashCode(slot);
            return 31 * (31 * scope + declaration.hashCode()) + status.hashCode();
        }

        @Override public boolean equals(Object other) {
            return other instanceof ConstraintKey key && owner.equals(key.owner)
                    && Objects.equals(slot, key.slot) && declaration.equals(key.declaration) && status == key.status;
        }
    }

    private static String indices(ValuePath path) {
        var positions = new ArrayList<String>();
        for (var step = path; step != null; step = step.parent()) {
            if (step.step() instanceof DataLocation.Index index) {
                positions.add(Integer.toString(index.position()));
            }
        }
        return String.join("/", positions.reversed());
    }

    record ValuePath(ValuePath parent, DataLocation.Step step) {
        static List<DataLocation.Step> steps(ValuePath at) {
            if (at == null) return List.of();
            var steps = new ArrayList<DataLocation.Step>();
            for (var path = at; path != null; path = path.parent()) {
                steps.add(path.step());
            }
            return steps.reversed();
        }
    }

    private record PendingValue(SymbolRef owner, ObjectValidationPlan.FieldRule field, int depth,
                                Optional<TransferValue> value, TransferValue.Structured container, ValuePath pathAnchor,
                                List<TransferValue.Structured> ancestors, boolean appendSlot) {
        PendingValue(SymbolRef owner, ObjectValidationPlan.FieldRule field, int depth,
                     Optional<TransferValue> value, TransferValue.Structured container, ValuePath path,
                     List<TransferValue.Structured> ancestors) {
            this(owner, field, depth, value, container, path, ancestors, false);
        }

        // A normal field stores its parent path until a diagnostic or a child needs the slot itself.
        ValuePath path() {
            return appendSlot ? new ValuePath(pathAnchor, new DataLocation.Slot(field.slot().symbol())) : pathAnchor;
        }

        PendingValue withValue(Optional<TransferValue> replacement) {
            return new PendingValue(owner, field, depth, replacement, container, pathAnchor, ancestors, appendSlot);
        }
    }

    private record ObjectContext(CancellationToken cancellation, boolean isDeferredDerivation) {
        void checkCancellation() {
            cancellation.throwIfCancellationRequested();
        }
    }

    record BasketContext(TransferEvent.StartBasket start, List<TopicDescriptor> topics,
                                 Map<SymbolId, SymbolId> domains, Set<SymbolId> topicScope) {
        static BasketContext of(TransferEvent.StartBasket event, ValidationPlan plan) {
            var topic = topic(plan, event.topic());
            var topics = new ArrayList<TopicDescriptor>();
            topics.add(topic);
            for (var ref : event.additionalTopics()) {
                topics.add(topic(plan, ref));
            }
            Map<SymbolId, SymbolId> supplied = new LinkedHashMap<>();
            for (var binding : event.domainBindings()) {
                if (!plan.snapshotId().equals(binding.generic().snapshot())
                        || !plan.snapshotId().equals(binding.concrete().snapshot())
                        || supplied.putIfAbsent(binding.generic().symbol(), binding.concrete().symbol()) != null) {
                    throw new ValidationStreamException("Invalid basket domain binding");
                }
            }
            Map<SymbolId, SymbolId> selected = new LinkedHashMap<>();
            for (var active : topics) {
                for (var binding : active.genericBindings()) {
                    var generic = binding.genericDomain();
                    var concrete = switch (binding.state()) {
                        case CONCRETE -> supplied.getOrDefault(generic, binding.alternatives().getFirst());
                        case DEFERRED -> supplied.get(generic);
                        case ABSTRACT -> null;
                    };
                    if (concrete != null) {
                        if (!binding.alternatives().contains(concrete)) {
                            throw new ValidationStreamException("Basket domain binding is outside the topic alternatives");
                        }
                        var previous = selected.putIfAbsent(generic, concrete);
                        if (previous != null && !previous.equals(concrete)) {
                            throw new ValidationStreamException("Basket topics disagree on a generic domain");
                        }
                    }
                }
            }
            if (!selected.keySet().containsAll(supplied.keySet())) {
                throw new ValidationStreamException("Unexpected basket domain binding");
            }
            var topicScope = new HashSet<SymbolId>();
            for (var active : topics) {
                var ancestor = active;
                while (topicScope.add(ancestor.symbol().symbol()) && ancestor.baseTopic().isPresent()) {
                    ancestor = topic(plan, ancestor.baseTopic().orElseThrow());
                }
            }
            return new BasketContext(event, List.copyOf(topics), Map.copyOf(selected), Set.copyOf(topicScope));
        }

        private static TopicDescriptor topic(ValidationPlan plan, SymbolRef ref) {
            if (!plan.snapshotId().equals(ref.snapshot())) {
                throw new ValidationStreamException("Basket topic belongs to another snapshot");
            }
            return plan.transferPlan().topic(ref)
                    .orElseThrow(() -> new ValidationStreamException("Basket topic does not belong to the plan"));
        }
    }
}
