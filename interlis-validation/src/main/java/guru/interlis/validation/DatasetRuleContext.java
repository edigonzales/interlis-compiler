package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CollectionType;
import guru.interlis.model.GeometryType;
import guru.interlis.model.DomainConstraint;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.MandatoryConstraint;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.PathExpression;
import guru.interlis.model.PathStep;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.SymbolId;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.validation.ValidationSession.ValuePath;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class DatasetRuleContext {
    final ValidationPlan plan;
    final DatasetFunctions functions = new DatasetFunctions();
    final ValidationTable keys;
    final ValidationTable temporary;
    private final boolean hasMalformedLinks;
    private final DatasetObjectStore objects;
    private final DatasetMetadata metadata;
    private final ReferenceResolver resolver;
    private final DatasetOptions options;
    private final boolean closedDelivery;
    private final List<SymbolRef> primaryTopics;
    private final Set<SymbolRef> deliveredTypes;
    private final DatasetReferences references;
    private final CancellationToken cancellation;

    DatasetRuleContext(ValidationPlan plan, ValidationStorage storage, DatasetMetadata metadata,
                       DatasetObjectStore objects, IdentityIndex identities, DatasetOptions options,
                       boolean completeDelivery, List<SymbolRef> primaryTopics, Set<SymbolRef> deliveredTypes,
                       DatasetReferences references, CancellationToken cancellation) {
        this.plan = plan;
        this.keys = storage.table(StorageArea.RULE_KEYS);
        this.temporary = storage.table(StorageArea.TEMPORARY);
        this.hasMalformedLinks = plan.hasRelationPaths() && new RelationPaths(temporary).hasMalformedLinks();
        this.metadata = metadata;
        this.objects = objects;
        this.resolver = new ReferenceResolver(plan, identities, objects, metadata);
        this.options = options;
        this.closedDelivery = completeDelivery && options.scope() == DatasetScope.SUPPLIED_DATASET;
        this.primaryTopics = primaryTopics;
        this.deliveredTypes = deliveredTypes;
        this.references = references;
        this.cancellation = cancellation;
    }

    boolean populationClosed(SymbolRef root) {
        if (!closedDelivery) {
            return false;
        }
        var transfer = plan.transferPlan();
        // A predefined ancestor can have no transfer descriptor of its own. Its population
        // still includes all planned concrete descendants, even when none were delivered.
        return transfer.object(root).isPresent() || transfer.objects().stream()
                .anyMatch(type -> type.transferable() && target(root, type.symbol()));
    }

    boolean suppliedPopulation(SymbolRef root) {
        return suppliedPopulation(root, false);
    }

    boolean suppliedPopulation(SymbolRef root, boolean primaryOnly) {
        if (!populationClosed(root)) return false;
        // An imported declaration or a header alone gives no evidence of a supplied population.
        if (!primaryOnly && deliveredTypes.stream().anyMatch(type -> target(root, type))) return true;
        var topic = plan.transferPlan().object(root).flatMap(object -> object.topic());
        if (topic.isEmpty()) return false;
        try (var cursor = metadata.baskets()) {
            for (var next = cursor.next(); next.isPresent(); next = cursor.next()) {
                visit();
                var basket = metadata.basket(next.orElseThrow());
                if ((!primaryOnly || basket.selected()) && topicActive(basket.event(), topic.orElseThrow())) return true;
            }
        }
        return false;
    }

    boolean geometryPopulationClosed() {
        return closedDelivery;
    }

    EvaluationResult geometryDerivation(Occurrence occurrence, guru.interlis.model.AttributeSymbol attribute) {
        var frame = new EvaluationFrame(plan, occurrence.object().data(), occurrence.partial(), this::visit,
                java.util.OptionalLong.empty(), cancellation).withDataset(new DatasetPathContext(this, occurrence));
        return DerivedValueResolver.resolve(attribute, frame);
    }

    boolean selectsView(guru.interlis.model.ViewSymbol view) {
        return plan.subjects().selectsView(view);
    }

    void visit() {
        cancellation.throwIfCancellationRequested();
    }

    GeometryEngine.Cursor geometryCursor(Predicate<StoredValueCodec.StoredObjectHeader> accepts,
                                         java.util.function.Function<Occurrence, List<GeometryEngine.Input>> select) {
        var entries = objects.scan();
        return new GeometryEngine.Cursor() {
            private java.util.Iterator<GeometryEngine.Input> values = java.util.Collections.emptyIterator();

            @Override public Optional<GeometryEngine.Input> next() {
                while (!values.hasNext()) {
                    var entry = entries.next();
                    if (entry.isEmpty()) {
                        return Optional.empty();
                    }
                    visit();
                    var value = entry.orElseThrow();
                    var header = objects.decodeHeader(value);
                    if (!header.projected() && accepts.test(header)) {
                        var stored = objects.decodeRetained(value, header);
                        values = select.apply(new Occurrence(header.handle(), stored)).iterator();
                    }
                }
                return Optional.of(values.next());
            }

            @Override public void close() {
                entries.close();
            }
        };
    }

    void forObjects(Predicate<StoredValueCodec.StoredObjectHeader> accepts, Consumer<Occurrence> consumer) {
        forObjects(false, accepts, consumer);
    }

    Set<SymbolRef> populationTypes(Set<SymbolRef> objectTypes, boolean selected) {
        return references.populationTypes(objectTypes, selected);
    }

    Set<SymbolRef> populationTypes() {
        return references.populationTypes(deliveredTypes, false);
    }

    void forPrimaryCandidates(DatasetRulePlan rule, Consumer<Occurrence> consumer) {
        forCandidates(Set.copyOf(rule.candidateTypes()),
                (basket, type) -> basket.selected() && candidate(rule, basket.event(), type), consumer);
    }

    void forCandidates(Set<SymbolRef> types, Consumer<Occurrence> consumer) {
        forCandidates(types, null, consumer);
    }

    void forCandidates(Set<SymbolRef> types, BiPredicate<DatasetMetadata.Basket, SymbolRef> accepts,
                       Consumer<Occurrence> consumer) {
        forCandidates(types, accepts, consumer, false);
    }

    void forViewCandidates(Set<SymbolRef> types, Consumer<Occurrence> consumer) {
        forCandidates(types, (basket, type) -> basket.selected(), consumer, true);
    }

    private void forCandidates(Set<SymbolRef> types, BiPredicate<DatasetMetadata.Basket, SymbolRef> accepts,
                               Consumer<Occurrence> consumer, boolean includeProjections) {
        boolean includeLinks = references.hasEmbeddedCandidates(types);
        var objectTypes = includeLinks ? types.stream().filter(type ->
                plan.object(type).descriptor().kind() != guru.interlis.model.SymbolKind.ASSOCIATION)
                .collect(java.util.stream.Collectors.toUnmodifiableSet()) : types;
        if (!Collections.disjoint(objectTypes, deliveredTypes)) {
            forObjects(includeProjections, header -> objectTypes.contains(header.type())
                    && (accepts == null || accepts.test(basket(header), header.type())), consumer);
        }
        if (includeLinks) {
            references.forLinks(cancellation, link -> {
                if (!types.contains(link.association())) {
                    return;
                }
                var header = objects.getHeader(link.source());
                if (accepts != null && !accepts.test(basket(header), link.association())) {
                    return;
                }
                var stored = objects.getRetained(header);
                var field = link.embeddedField();
                if (field.isEmpty()) {
                    consumer.accept(new Occurrence(header.handle(), stored));
                    return;
                }
                var value = stored.event().object().value(field.orElseThrow()).orElseThrow();
                consumer.accept(new Occurrence(header.handle(), stored, linkPayload(link, value), link));
            });
        }
    }

    private static TransferValue.Structured linkPayload(RelationProjector.Link link, TransferValue value) {
        if (value instanceof TransferValue.Structured payload) {
            return payload;
        }
        var roles = new LinkedHashMap<SymbolRef, TransferValue>();
        for (var endpoint : link.endpoints()) {
            endpoint.supplied().ifPresent(supplied -> roles.put(endpoint.role(), supplied));
        }
        return new TransferValue.Structured(link.association(), roles);
    }

    void forUniqueObjects(Set<SymbolRef> types, Consumer<Occurrence> consumer) {
        forObjects(true, header -> types.contains(header.type()), consumer);
    }

    private void forObjects(boolean includeProjections, Predicate<StoredValueCodec.StoredObjectHeader> accepts,
                            Consumer<Occurrence> consumer) {
        forHeaders((entry, header) -> {
            if ((includeProjections || !header.projected()) && accepts.test(header)) {
                var stored = objects.decodeRetained(entry, header);
                consumer.accept(new Occurrence(header.handle(), stored));
            }
        });
    }

    private void forHeaders(BiConsumer<EntryCursor.Entry, StoredValueCodec.StoredObjectHeader> consumer) {
        try (var cursor = objects.scan()) {
            for (var next = cursor.next(); next.isPresent(); next = cursor.next()) {
                visit();
                var entry = next.orElseThrow();
                consumer.accept(entry, objects.decodeHeader(entry));
            }
        }
    }

    DatasetMetadata.Basket basket(StoredValueCodec.StoredObjectHeader header) {
        return metadata.basket(header.basket());
    }

    Occurrence occurrence(ObjectHandle handle) {
        return new Occurrence(handle, objects.get(handle));
    }

    Occurrence retainedOccurrence(ObjectHandle handle) {
        return new Occurrence(handle, objects.getRetained(handle));
    }

    void initializeScopes(DatasetRulePlan rule, boolean basketRule,
                          BiConsumer<Long, DatasetScopeStore.Completeness> consumer) {
        if (!basketRule) {
            // A reference model can extend a primary topic without contributing a primary population.
            boolean selected = primaryTopics.stream().anyMatch(topic -> selectsPopulation(rule, List.of(topic)));
            if (selected) {
                consumer.accept(0L, closedDelivery ? DatasetScopeStore.Completeness.CLOSED_DELIVERY
                        : DatasetScopeStore.Completeness.OPEN);
            }
            return;
        }
        try (var cursor = metadata.baskets()) {
            for (var next = cursor.next(); next.isPresent(); next = cursor.next()) {
                visit();
                var basket = metadata.basket(next.orElseThrow());
                long ordinal = basket.handle().ordinal();
                if (basket.input().descriptor().role() != InputRole.PRIMARY) {
                    continue;
                }
                var active = new ArrayList<>(basket.event().additionalTopics());
                active.addFirst(basket.event().topic());
                if (!selectsPopulation(rule, active)) {
                    continue;
                }
                var completeness = metadata.basketClosed(ordinal)
                        ? DatasetScopeStore.Completeness.CLOSED_BY_TRANSFER : DatasetScopeStore.Completeness.OPEN;
                consumer.accept(ordinal, completeness);
            }
        }
    }

    DataLocation scopeLocation(DatasetRulePlan rule, long ordinal) {
        var root = rule.key().applicationRoot();
        if (ordinal == 0) {
            return new DataLocation(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                    Optional.of(root), List.of());
        }
        var basket = metadata.basket(ordinal);
        return new DataLocation(basket.input().header().source(), basket.event().id(),
                Optional.empty(), Optional.empty(), Optional.of(root), List.of());
    }

    private boolean selectsPopulation(DatasetRulePlan rule, List<SymbolRef> active) {
        if (rule.declaration().target().isPresent()) {
            var declaringTopic = rule.declaration().owner().map(plan::ref)
                    .filter(topic -> plan.transferPlan().topic(topic).isPresent());
            if (declaringTopic.isPresent() && active.stream().noneMatch(
                    topic -> topicSpecializes(topic, declaringTopic.orElseThrow()))) {
                return false;
            }
        }
        for (var topic : active) {
            visit();
            var descriptor = plan.transferPlan().topic(topic).orElseThrow();
            for (var type : descriptor.objectTypes()) {
                if ((rule.candidateTypes().contains(type) || rule.key().applicationRoot().equals(type))
                        && plan.subjects().selectsTopic(topic)) {
                    return true;
                }
            }
        }
        return false;
    }

    java.util.OptionalLong countPopulation(long basketOrdinal, guru.interlis.model.ObjectArgumentType type) {
        var roots = type.restrictions().isEmpty()
                ? type.base().map(plan::ref).stream().toList() : type.restrictions().stream().map(plan::ref).toList();
        if (basketOrdinal == 0 ? !closedDelivery : !metadata.basketClosed(basketOrdinal)) {
            return java.util.OptionalLong.empty();
        }
        var counts = new DatasetScopeCounts();
        Predicate<SymbolRef> matches = candidate -> roots.isEmpty() || roots.stream().anyMatch(root -> target(root, candidate));
        forHeaders((entry, header) -> {
            if (!header.projected() && (basketOrdinal == 0 || header.basket() == basketOrdinal)
                    && basket(header).selected() && matches.test(header.type())) {
                counts.candidates++;
            }
        });
        if (references.populationTypes(Set.of(), true).stream().anyMatch(matches)) {
            references.forLinks(cancellation, link -> {
                if (link.embeddedField().isPresent() && matches.test(link.association())) {
                    var header = objects.getHeader(link.source());
                    if ((basketOrdinal == 0 || header.basket() == basketOrdinal) && basket(header).selected()) {
                        counts.candidates++;
                    }
                }
            });
        }
        return java.util.OptionalLong.of(counts.candidates);
    }

    boolean candidate(DatasetRulePlan rule, Occurrence occurrence, SymbolRef type) {
        return candidate(rule, occurrence.basket(), type);
    }

    boolean candidate(DatasetRulePlan rule, TransferEvent.StartBasket basket, SymbolRef type) {
        if (!rule.candidateTypes().contains(type)) {
            return false;
        }
        return rule.declaration().target().isEmpty()
                || rule.declaration().owner().map(plan::ref).filter(topic -> plan.transferPlan().topic(topic).isPresent())
                    .map(topic -> topicActive(basket, topic)).orElse(true);
    }

    boolean target(SymbolRef root, Occurrence occurrence) {
        return target(root, occurrence.data().type());
    }

    boolean target(SymbolRef root, SymbolRef candidate) {
        var type = plan.transferPlan().object(candidate).orElseThrow();
        return ModelValueRules.specializes(plan, type, List.of(plan.canonical(root.symbol())));
    }

    private boolean topicActive(TransferEvent.StartBasket basket, SymbolRef topic) {
        if (topicSpecializes(basket.topic(), topic)) {
            return true;
        }
        for (var additional : basket.additionalTopics()) {
            if (topicSpecializes(additional, topic)) {
                return true;
            }
        }
        return false;
    }

    private boolean topicSpecializes(SymbolRef actual, SymbolRef ancestor) {
        var current = Optional.of(actual);
        while (current.isPresent()) {
            if (plan.canonical(current.orElseThrow().symbol()).equals(plan.canonical(ancestor.symbol()))) {
                return true;
            }
            current = current.flatMap(plan.transferPlan()::topic).flatMap(topic -> topic.baseTopic());
        }
        return false;
    }

    boolean declaredComplete(SymbolRef root) {
        return populationClosed(root);
    }

    Optional<ExpressionProgram> program(ExpressionId id) {
        return plan.datasetExpression(id);
    }

    EvaluationResult evaluate(ExpressionProgram program, Occurrence occurrence) {
        return program.evaluate(frame(occurrence));
    }

    EvaluationFrame frame(Occurrence occurrence) {
        var frame = new EvaluationFrame(plan, occurrence.data(), occurrence.partial(), this::visit,
                java.util.OptionalLong.empty(), cancellation).withDataset(new DatasetPathContext(this, occurrence));
        if (occurrence.embeddedLink() != null) {
            frame = frame.withParents(List.of(occurrence.object().data()));
        }
        return frame;
    }

    void checkDeferredConstraints(ValidationSession report) {
        if (!plan.hasDeferredPaths()) {
            return;
        }
        var relations = new RelationProjector(plan);
        forObjects(header -> basket(header).selected(), occurrence -> {
            var root = occurrence.object().data();
            var object = plan.object(root.type());
            var basket = ValidationSession.BasketContext.of(occurrence.basket(), plan);
            var frame = new EvaluationFrame(plan, root, occurrence.partial(), this::visit,
                    java.util.OptionalLong.empty(), cancellation).withDataset(new DatasetPathContext(this, occurrence));
            var traversal = new DeferredTraversal(report, occurrence, basket);
            traversal.check(root, object, frame, null);
            for (var entry : root.values().entrySet()) {
                visit();
                if (entry.getValue() instanceof TransferValue.Structured payload) {
                    relations.embedded(occurrence.handle(), object.descriptor(), entry.getKey(), payload, occurrence.basket())
                            .ifPresent(link -> traversal.check(payload,
                                    plan.object(payload.type()), frame.withDataset(new DatasetPathContext(this, occurrence, payload, link))
                                            .descend(root, payload),
                                    new ValuePath(null, new DataLocation.Slot(entry.getKey()))));
                }
            }
        });
    }

    private final class DeferredTraversal {
        private final ValidationSession report;
        private final Occurrence occurrence;
        private final ValidationSession.BasketContext basket;
        private final ArrayDeque<Children<?>> pending = new ArrayDeque<>();

        DeferredTraversal(ValidationSession report, Occurrence occurrence, ValidationSession.BasketContext basket) {
            this.report = report;
            this.occurrence = occurrence;
            this.basket = basket;
        }

        void check(TransferValue.Structured current, ObjectValidationPlan type, EvaluationFrame frame, ValuePath path) {
            object(current, type, frame, path);
            while (!pending.isEmpty()) {
                var next = pending.peek();
                if (!next.advance()) {
                    pending.pop();
                }
            }
        }

        // Keep only open iterators. A newly opened child runs before its parent's next sibling.
        private <T> void descend(Iterator<T> children, Consumer<T> check) {
            if (children.hasNext()) {
                pending.push(new Children<>(children, check));
            }
        }

        private void object(TransferValue.Structured current, ObjectValidationPlan object,
                            EvaluationFrame frame, ValuePath path) {
            for (var declaration : object.constraints()) {
                visit();
                if (declaration.definition() instanceof MandatoryConstraint mandatory
                        && ValidationSession.ruleApplies(plan, declaration, basket.topicScope())) {
                    var program = plan.expression(mandatory.condition());
                    if (plan.requiresDataset(program)) {
                        report.recordDatasetConstraint(occurrence, current.type(), Optional.empty(), declaration,
                                path, program.evaluate(frame));
                    }
                }
            }
            descend(object.fields().iterator(), field -> {
                visit();
                var slot = field.slot().symbol();
                var at = new ValuePath(path, new DataLocation.Slot(slot));
                var value = current.value(slot);
                if (field.derived() && (value.isEmpty() || plan.derivedNeedsDataset(slot.symbol()))) {
                    var result = DerivedValueResolver.resolve(field.slot().attribute(), frame);
                    if (plan.derivedNeedsDataset(slot.symbol())) {
                        var computed = report.checkDeferredDerivation(occurrence, field, result, basket, current, at, frame);
                        value = value.or(() -> computed);
                    } else if (value.isEmpty()) {
                        value = switch (result) {
                            case EvaluationResult.Known known -> Optional.of(known.value());
                            case EvaluationResult.KnownNumber number -> Optional.of(number.value().asValue());
                            default -> Optional.empty();
                        };
                    }
                }
                if (value.isPresent()) {
                    value(current, frame, field, 0, value.orElseThrow(), at);
                }
            });
        }

        private void value(TransferValue.Structured owner, EvaluationFrame frame,
                           ObjectValidationPlan.FieldRule field, int depth, TransferValue value, ValuePath path) {
            visit();
            var rules = field.values().get(depth);
            var domain = rules.genericDomain().map(basket.domains()::get);
            var effective = domain.flatMap(plan::domainType).orElse(rules.type());
            if (!(value instanceof TransferValue.Malformed)
                    && (ValueFamilies.match(effective, value) != ValueFamilies.Match.YES
                    || value instanceof TransferValue.Text text && text.value().isEmpty())) {
                return;
            }
            for (var declaration : rules.constraints(domain)) {
                visit();
                if (declaration.definition() instanceof DomainConstraint constraint) {
                    var program = plan.expression(constraint.condition());
                    if (plan.requiresDataset(program)) {
                        report.recordDatasetConstraint(occurrence, owner.type(), Optional.of(field.slot().symbol()),
                                declaration, path, program.evaluate(frame.withCurrent(value)));
                    }
                }
            }
            if (rules.type() instanceof CollectionType collection && value instanceof TransferValue.Repeated repeated
                    && collection.collectionKind() == repeated.kind()) {
                var children = repeated.values().listIterator();
                descend(children, child -> value(owner, frame, field, depth + 1, child,
                        new ValuePath(path, new DataLocation.Index(children.nextIndex()))));
            } else if (effective instanceof GeometryType curve
                    && curve.lineAttributes().isPresent()
                    && (value instanceof TransferValue.InvalidGeometry
                    || value instanceof TransferGeometry geometry && GeometryRules.accepts(curve, geometry, occurrence.partial()))) {
                var roots = curve.lineAttributes().stream().toList();
                var lines = GeometryRules.lineAttributes(value, path, DatasetRuleContext.this::visit);
                descend(lines.iterator(), line -> {
                    var child = line.value();
                    var type = plan.object(child.type());
                    if (type != null && plan.assignable(roots, type)) {
                        object(child, type, frame.descend(owner, child), line.path());
                    }
                });
            } else if (rules.type() instanceof StructureValueType structure && value instanceof TransferValue.Structured child) {
                var type = plan.object(child.type());
                if (type != null && plan.assignable(structure, type)) {
                    object(child, type, frame.descend(owner, child), path);
                }
            }
        }

        private record Children<T>(Iterator<T> values, Consumer<T> check) {
            boolean advance() {
                if (!values.hasNext()) {
                    return false;
                }
                check.accept(values.next());
                return true;
            }
        }
    }

    EvaluationResult relationTargets(Occurrence source, SymbolId association, SymbolId sourceRole, SymbolId targetRole) {
        return relationTargets(source.handle(), source.stored().basket(), source.partial(), association, sourceRole, targetRole,
                () -> source.location(List.of(new DataLocation.Slot(plan.ref(sourceRole)))));
    }

    // DEFINED only needs target identity, uniqueness and completeness. Do not decode the target payload.
    StoredValueCodec.StoredObjectHeader completeHeader(ObjectHandle handle) {
        var header = objects.getHeader(handle);
        if (header.consistency() != TransferEvent.Consistency.COMPLETE
                || basket(header).event().consistency() != TransferEvent.Consistency.COMPLETE) {
            throw new FunctionContext.Unavailable(EvaluationResult.MissingContext.POPULATION);
        }
        return header;
    }

    EvaluationResult relationTargets(ObjectHandle handle, long basket, boolean partial,
                                     SymbolId association, SymbolId sourceRole, SymbolId targetRole,
                                     java.util.function.Supplier<DataLocation> location) {
        var paths = new RelationPaths(temporary);
        if (paths.hasUnresolved(handle, sourceRole, targetRole)) {
            return new EvaluationResult.BlockedByViolation(location.get());
        }
        var type = plan.transferPlan().object(plan.ref(association)).orElseThrow();
        var external = type.slots().stream().filter(guru.interlis.transfer.RoleSlot.class::isInstance)
                .map(guru.interlis.transfer.RoleSlot.class::cast).map(guru.interlis.transfer.RoleSlot::role)
                .anyMatch(role -> role.external() && role.targetRoots().stream().map(plan::ref)
                        .anyMatch(root -> !populationClosed(root)));
        if (partial || external) {
            return EvaluationResult.MissingContext.POPULATION;
        }
        boolean malformed = hasMalformedLinks && (paths.hasMalformedOrigin(basket, sourceRole)
                || paths.hasMalformedTarget(handle, sourceRole, targetRole));
        return new EvaluationResult.KnownObjects(() -> paths.firstTwo(handle, sourceRole, targetRole, this::visit),
                () -> paths.count(handle, sourceRole, targetRole, this::visit),
                () -> paths.targets(handle, sourceRole, targetRole, this::visit), malformed
                        ? Optional.of(new EvaluationResult.BlockedByViolation(location.get()))
                        : Optional.empty());
    }

    ReferenceResolver.Result resolveRole(Occurrence occurrence, TransferValue.Reference reference,
                                         guru.interlis.model.RoleSymbol role) {
        visit();
        return resolver.resolve(occurrence.stored().context(), reference, role.targetRoots(), role.external());
    }

    ReferenceResolver.Result resolve(Occurrence occurrence, TransferValue.Reference reference, ReferenceType type) {
        visit();
        return resolver.resolve(occurrence.stored().context(), reference, type.targetRoots(), type.external());
    }

    guru.interlis.execution.CancellationToken cancellation() {
        return cancellation;
    }

    TypeDescriptor valueType(ExpressionProgram program, Occurrence occurrence) {
        return valueType(program, occurrence.data());
    }

    TypeDescriptor valueType(ExpressionProgram program, TransferValue root) {
        var declared = plan.effectiveType(program.expression().typeId()).orElse(null);
        if (!(program.expression() instanceof PathExpression path)) {
            return declared;
        }
        TransferValue current = root;
        ObjectValidationPlan.FieldRule field = null;
        for (var step : path.path().steps()) {
            if (step instanceof PathStep.ThisStep) {
                current = root;
                continue;
            }
            if (!(step instanceof PathStep.AttributeStep attribute)
                    || !(current instanceof TransferValue.Structured structure)) {
                return declared;
            }
            var type = plan.object(structure.type());
            if (type == null || (field = plan.field(type, attribute.target())) == null) {
                return declared;
            }
            current = structure.value(field.slot().symbol()).orElse(TransferValue.Undefined.INSTANCE);
        }
        return field == null ? declared : plan.effectiveType(field.slot().effectiveType().type()).orElse(declared);
    }

    ValueSemantics semantics(Occurrence occurrence) {
        return new ValueSemantics(plan,
                occurrence.partial(), plan.symbol(occurrence.data().type().symbol()).orElseThrow().header().languageVersion(),
                this::visit, (reference, type) -> {
                    if (!(type instanceof ReferenceType target)) {
                        return Optional.empty();
                    }
                    var result = resolver.resolve(occurrence.stored().context(), reference, target.targetRoots(), target.external());
                    if (result instanceof ReferenceResolver.Ambiguous || result instanceof ReferenceResolver.InvalidTarget) {
                        return Optional.empty();
                    }
                    return Optional.of(switch (reference.target()) {
                        case guru.interlis.transfer.TransferIdentity.TransferId tid ->
                                new StableIdentity("tid:" + occurrence.stored().input(), tid.value());
                        case guru.interlis.transfer.TransferIdentity.ObjectOid oid -> {
                            var identity = StableIdentity.bind(occurrence.input().namespaces(), oid.value());
                            yield new StableIdentity("oid:" + identity.namespace(), identity.value());
                        }
                    });
                }, oid -> StableIdentity.bind(occurrence.input().namespaces(), oid));
    }

    byte[] indexKey(byte tag, int rule, long scope, CanonicalKey key) {
        byte[] value = key.bytes();
        return ByteBuffer.allocate(1 + Integer.BYTES + Long.BYTES + value.length)
                .put(tag).putInt(rule).putLong(scope).put(value).array();
    }

    record Occurrence(ObjectHandle handle, StoredValueCodec.StoredObject stored, TransferValue.Structured data,
                      RelationProjector.Link embeddedLink) {
        Occurrence(ObjectHandle handle, StoredValueCodec.StoredObject stored) {
            this(handle, stored, stored.event().object().data(), null);
        }

        TransferEvent.StartBasket basket() { return stored.context().event(); }
        StoredValueCodec.StoredInput input() { return stored.context().input(); }
        boolean selected() { return stored.context().selected(); }

        TransferObject object() {
            return stored.event().object();
        }

        boolean partial() {
            return basket().consistency() != TransferEvent.Consistency.COMPLETE
                    || stored.event().consistency() != TransferEvent.Consistency.COMPLETE;
        }

        DataLocation location(List<DataLocation.Step> path) {
            var id = object().identity();
            if (embeddedLink != null) {
                var embeddedPath = new ArrayList<DataLocation.Step>();
                embeddedPath.add(new DataLocation.Slot(embeddedLink.embeddedField().orElseThrow()));
                embeddedPath.addAll(path);
                path = embeddedPath;
            }
            return new DataLocation(id.source().or(() -> input().header().source()), id.currentBasket(),
                    id.tid(), id.oid(), Optional.of(object().type()), path);
        }

        List<String> witness() {
            var id = object().identity();
            return List.of(input().descriptor().id().value(), id.currentBasket().value(),
                    id.oid().map(oid -> oid.value()).or(() -> id.tid().map(tid -> tid.value())).orElse(""));
        }
    }
}
