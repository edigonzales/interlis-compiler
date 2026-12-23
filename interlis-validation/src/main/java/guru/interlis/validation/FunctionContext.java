package guru.interlis.validation;

import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.GeometryType;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferValue;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Read-only, synchronous services for a single function evaluation. Do not retain this context. */
public final class FunctionContext {
    final EvaluationFrame frame;
    private final FunctionInvoker call;
    GeometryEvidence evidence;
    private RolePredicate roles;

    FunctionContext(EvaluationFrame frame, FunctionInvoker call) {
        this.frame = frame;
        this.call = call;
    }

    /**
     * Prepares an immutable or session-confined value for a zero-based argument, e.g. a spatial
     * index. Equal constant inputs to this function with the same immutable qualifier and result
     * class share one non-null preparation per dataset. Frozen host parameters are constant
     * within the plan. Dynamic inputs are prepared each time.
     * The factory must depend only on that input, the qualifier and the dataset. Do not capture
     * the context in the result. Requires declared dataset access.
     * @throws IllegalStateException if the implementation did not declare dataset access
     */
    public <T> T prepareArgument(int index, Object qualifier, Class<T> type, Supplier<T> factory) {
        checkpoint();
        if (!call.dataset()) throw new IllegalStateException("Function must declare requiresDataset()");
        var key = call.argumentKey(index);
        if (key == null) return java.util.Objects.requireNonNull(factory.get());
        return frame.session().orElseThrow().functions.prepare(call.canonical(), key,
                java.util.Objects.requireNonNull(qualifier), type, factory);
    }

    /**
     * Shares one non-null value per immutable key and type across functions in this dataset.
     * Include provider identity and configuration in the key. Do not retain the context.
     * The session owns each factory result and closes AutoCloseable values after evaluation,
     * including cancellation. Requires dataset access. Factory exceptions propagate.
     */
    public <T> T sessionValue(Object key, Class<T> type, Supplier<T> factory) {
        checkpoint();
        if (!call.dataset()) throw new IllegalStateException("Function must declare requiresDataset()");
        return frame.session().orElseThrow().functions.value(java.util.Objects.requireNonNull(key),
                java.util.Objects.requireNonNull(type), java.util.Objects.requireNonNull(factory));
    }

    TransferValue.Reference reference;
    DatasetPathContext referenceOrigin;

    /** Returns a typed reference to exactly one population member in this dataset. Missing or
     * ambiguous selections leave the rule open. The transfer-local identity remains scoped to
     * the member's own input. Return the result directly from a reference-valued function. */
    public TransferValue uniqueReference(TransferValue candidates) {
        checkpoint();
        if (!call.dataset() || !(call.resultType() instanceof guru.interlis.model.ReferenceType type))
            throw new IllegalStateException("Expected a dataset function returning a reference");
        if (!(candidates instanceof TransferValue.Repeated items) || items.values().isEmpty())
            throw new Unavailable(EvaluationResult.MissingContext.DATASET_REFERENCE);
        if (items.values().size() > 1) return unsupported();
        var dataset = frame.session().orElseThrow();
        var row = dataset.functions.origins.get(items.values().getFirst());
        if (row == null || row.embeddedLink() != null
                || !ModelValueRules.specializes(frame.plan(), frame.plan().transferPlan().object(row.data().type()).orElseThrow(),
                        type.targetRoots())) return unsupported();
        var identity = row.object().identity();
        if (!type.external() && !row.stored().context().handle().equals(
                frame.dataset().orElseThrow().occurrence().stored().context().handle())) return unsupported();
        var key = identity.tid().<guru.interlis.transfer.TransferIdentity.ObjectKey>map(t -> t)
                .or(() -> identity.oid().map(o -> o));
        if (key.isEmpty()) throw new Unavailable(EvaluationResult.MissingContext.DATASET_REFERENCE);
        reference = new TransferValue.Reference(key.get(), Optional.of(identity.currentBasket()), type.external(), Optional.empty());
        referenceOrigin = new DatasetPathContext(dataset, row);
        return reference;
    }

    /** Attaches a spatial witness to a false Boolean result of this call. */
    public void evidence(GeometryEvidence value) {
        evidence = java.util.Objects.requireNonNull(value);
    }

    /** Reads the effective field of the selected row while visiting an ALL argument. */
    public TransferValue attribute(SymbolRef field) {
        if (!(frame.current() instanceof TransferValue.Structured row)) {
            throw new IllegalStateException("No current object");
        }
        return attribute(row, field);
    }

    /** Stops this call and records unsupported semantics for the affected rule. */
    public TransferValue unsupported() {
        throw new Unavailable(EvaluationResult.Unsupported.INSTANCE);
    }

    /** Returns the non-null geometry input for a bound surface or line attribute in this schema.
     * Missing geometry parameters leave the rule open.
     * @throws IllegalArgumentException for an unrelated revision or a non-geometry declaration
     */
    public GeometryEngine.Input geometryInput(SymbolRef attribute, TransferGeometry geometry) {
        checkpoint();
        var plan = frame.plan();
        if (!attribute.snapshot().equals(plan.snapshotId())
                || !(plan.symbol(attribute.symbol()).orElse(null) instanceof AttributeSymbol field)
                || !(plan.effectiveType(field.declaredType()).orElse(null) instanceof GeometryType type)) {
            throw new IllegalArgumentException("Expected geometry attribute from this schema");
        }
        return GeometryParameters.input(geometry, type, frame.geometryLocation(List.of(new DataLocation.Slot(attribute))),
                field.languageVersion(),
                id -> GeometryParameters.coordinate(plan, frame.domains(), id), frame.partial());
    }

    /** Returns the frozen host value, or empty if the parameter has no binding. */
    public Optional<TransferValue> parameter(SymbolRef symbol) {
        checkpoint();
        return Optional.ofNullable(frame.plan().bindings().parameters().get(symbol));
    }

    /** Optional geometry service selected by the host. */
    public Optional<GeometryEngine> geometry() {
        return frame.plan().bindings().geometry();
    }

    /** Original data location, including the first real origin of a virtual view row. */
    public DataLocation location() {
        return frame.geometryLocation(List.of());
    }

    /**
     * Reads an effective attribute of an argument, including a calculated view attribute.
     * Undefined values are preserved. Missing context or a blocked value interrupts the call
     * and is recorded by the validator under the original constraint.
     */
    public TransferValue attribute(TransferValue.Structured object, SymbolRef attribute) {
        checkpoint();
        var plan = frame.plan();
        if (!plan.snapshotId().equals(attribute.snapshot()) || !plan.snapshotId().equals(object.type().snapshot())) {
            throw new IllegalArgumentException("Attribute and object must belong to this schema");
        }
        return readAttribute(objectFrame(object), object, attribute.symbol());
    }

    static TransferValue readAttribute(EvaluationFrame frame, TransferValue.Structured object,
                                       guru.interlis.model.SymbolId attribute) {
        var result = ExpressionEvaluator.attribute(frame, object, attribute);
        return switch (result) {
            case EvaluationResult.Known known -> known.value();
            case EvaluationResult.KnownNumber number -> number.value().asValue();
            case EvaluationResult.UndefinedByData ignored -> TransferValue.Undefined.INSTANCE;
            default -> throw new Unavailable(result);
        };
    }

    /**
     * Visits the supplied type and its subtypes including reference inputs in dataset traversal
     * order without collecting them. Requires a complete population and a function declaring
     * requiresDataset(). Missing populations leave the rule open. A supplied empty
     * basket counts as an empty population, a header or import alone does not.
     * @throws IllegalArgumentException for a type outside this schema revision
     * @throws IllegalStateException if the function did not declare dataset access
     */
    public void forEachObject(SymbolRef type, Consumer<TransferValue.Structured> visitor) {
        visitObjects(type, occurrence -> visitor.accept(occurrence.data()));
    }

    /**
     * Visits the current object’s bound values synchronously, including repeated occurrences.
     * A projection uses its single base. Empty roles yield no items. Missing context interrupts
     * the call. Declare dataset and relation access before traversing a role.
     * @throws IllegalArgumentException if the path belongs to another revision
     * @throws IllegalStateException for undeclared relation access
     */
    public void forEachValue(FunctionPath path, Consumer<TransferValue> visitor) {
        checkpoint();
        path.visit(frame, true, call.dataset() && call.requiresRelations(), java.util.Objects.requireNonNull(visitor));
    }

    /** Like {@link #forEachValue(FunctionPath, Consumer)}, starting at a population member.
     * Role traversal requires the original occurrence returned by {@link #population}.
     */
    public void forEachValue(TransferValue.Structured object, FunctionPath path, Consumer<TransferValue> visitor) {
        checkpoint();
        if (!frame.plan().snapshotId().equals(object.type().snapshot())) {
            throw new IllegalArgumentException("Unrelated object revision");
        }
        path.visit(objectFrame(object), false, call.dataset() && call.requiresRelations(), java.util.Objects.requireNonNull(visitor));
    }

    /** Collects a BAG of the complete population, tracking original occurrences for indexed role access
     * by subsequent functions in this session. The result preserves dataset traversal order.
     */
    public TransferValue.Repeated population(SymbolRef type) {
        var objects = new java.util.ArrayList<TransferValue>();
        visitObjects(type, occurrence -> {
            frame.session().orElseThrow().functions.origins.put(occurrence.data(), occurrence);
            objects.add(occurrence.data());
        });
        return new TransferValue.Repeated(guru.interlis.model.CollectionKind.BAG, objects);
    }

    void visitObjects(SymbolRef type, Consumer<DatasetRuleContext.Occurrence> visitor) {
        checkpoint();
        if (!call.dataset()) throw new IllegalStateException("Function must declare requiresDataset()");
        if (!frame.plan().snapshotId().equals(type.snapshot())
                || frame.plan().symbol(type.symbol()).isEmpty()) {
            throw new IllegalArgumentException("Population type must belong to this schema");
        }
        var data = frame.session().orElseThrow();
        if (!data.suppliedPopulation(type)) throw new Unavailable(EvaluationResult.MissingContext.POPULATION);
        var types = data.populationTypes().stream().filter(candidate -> data.target(type, candidate))
                .collect(Collectors.toUnmodifiableSet());
        data.forCandidates(types, occurrence -> {
            checkpoint();
            if (occurrence.partial()) throw new Unavailable(EvaluationResult.MissingContext.POPULATION);
            visitor.accept(occurrence);
        });
    }

    FunctionContext forOccurrence(DatasetRuleContext.Occurrence member) {
        return new FunctionContext(frame.session().orElseThrow().frame(member), call);
    }

    private EvaluationFrame objectFrame(TransferValue.Structured object) {
        if (call.dataset() && object != frame.current()) {
            var data = frame.session().orElseThrow();
            var source = data.functions.origins.get(object);
            if (source != null) return data.frame(source);
        }
        return frame.withCurrent(object);
    }

    /** Geometry with the population member's source location and resolved domains. */
    public GeometryEngine.Input geometryInput(TransferValue.Structured object, SymbolRef attribute, TransferGeometry geometry) {
        return new FunctionContext(objectFrame(object), call).geometryInput(attribute, geometry);
    }

    /** Binds a nonempty sequence of single-valued association roles for DEFINED.
     * Requires dataset and relation access. The returned predicate is valid only for this call and
     * accepts objects from {@link #population}. Ambiguous, incomplete and unresolved paths interrupt
     * evaluation. Only an absent optional role yields false.
     */
    public java.util.function.Predicate<TransferValue.Structured> definedRoles(SymbolRef type, List<String> names) {
        if (!call.dataset() || !call.requiresRelations()) throw new IllegalStateException("Role access not declared");
        if (roles == null) roles = new RolePredicate(frame.session().orElseThrow());
        return roles.bind(type, names);
    }

    static final class Unavailable extends RuntimeException {
        final EvaluationResult result;

        Unavailable(EvaluationResult result) {
            super(null, null, false, false);
            this.result = result;
        }
    }

    /** Throws if the active validation operation was cancelled. */
    public void checkpoint() {
        frame.visit().run();
    }
}
