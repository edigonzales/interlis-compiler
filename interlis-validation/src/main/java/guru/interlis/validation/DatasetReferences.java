package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CollectionType;
import guru.interlis.model.GeometryType;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.RoleSymbol;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.TransferIdentity;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.validation.ValidationSession.ValuePath;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** Visits the retained values once all input identities are known. */
final class DatasetReferences {
    private final ValidationPlan plan;
    private final DatasetMetadata metadata;
    private final StoredValueCodec codec;
    private final DatasetObjectStore objects;
    private final boolean closedDelivery;
    private final ValidationSession report;
    private final ReferenceResolver resolver;
    private final IdentityIndex identities;
    private final RelationProjector relations;
    private final ValidationTable links;
    private final RelationGroups groups;
    private final Set<SymbolRef> embeddedTypes = new HashSet<>();
    private final Set<SymbolRef> selectedEmbeddedTypes = new HashSet<>();
    private long linkOrdinal;

    DatasetReferences(ValidationPlan plan, ValidationStorage storage, StoredValueCodec codec, DatasetMetadata metadata,
                      DatasetObjectStore objects, IdentityIndex identities, DatasetOptions options,
                      boolean completeDelivery, ValidationSession report) {
        this.plan = plan;
        this.metadata = metadata;
        this.codec = codec;
        this.objects = objects;
        this.closedDelivery = completeDelivery && options.scope() == DatasetScope.SUPPLIED_DATASET;
        this.report = report;
        this.resolver = new ReferenceResolver(plan, identities, objects, metadata);
        this.identities = identities;
        this.relations = new RelationProjector(plan);
        this.links = storage.table(StorageArea.LINKS);
        this.groups = new RelationGroups(storage, plan);
    }

    void check(boolean hasReferencesOrLinks, CancellationToken cancellation) {
        identities.checkStableCollisions(cancellation, this::identityConflict);
        if (!hasReferencesOrLinks) {
            return;
        }
        var traversal = new Traversal();
        try (var cursor = objects.scan()) {
            for (var next = cursor.next(); next.isPresent(); next = cursor.next()) {
                cancellation.throwIfCancellationRequested();
                var entry = next.orElseThrow();
                var header = objects.decodeHeader(entry);
                if (header.projected()) {
                    continue;
                }
                var stored = objects.decodeRetained(entry, header);
                var basket = stored.context();
                var object = stored.event().object();
                var context = new Context(basket, object, cancellation);
                projectLinks(header.handle(), context);
                if (basket.selected()) {
                    traversal.check(context);
                }
            }
        }
    }

    private void identityConflict(ObjectHandle first, ObjectHandle duplicate) {
        var original = objects.getHeader(first);
        var stored = objects.getHeader(duplicate);
        var input = metadata.basket(stored.basket()).input();
        var identity = objects.identity(stored);
        var other = metadata.basket(original.basket()).input();
        var originalIdentity = objects.identity(original);
        report.identityConflict(stored.type(), identityLocation(stored.type(), identity, input),
                List.of(other.descriptor().id().value(), originalIdentity.currentBasket().value(),
                        input.descriptor().id().value(), identity.currentBasket().value()),
                identityLocation(original.type(), originalIdentity, other));
    }

    private static DataLocation identityLocation(SymbolRef type, TransferIdentity id,
                                                 StoredValueCodec.StoredInput input) {
        return new DataLocation(id.source().or(() -> input.header().source()), id.currentBasket(),
                id.tid(), id.oid(), Optional.of(type), List.of());
    }

    private void projectLinks(ObjectHandle handle, Context context) {
        var object = context.object();
        var basket = context.basket();
        var type = plan.transferPlan().object(object.type()).orElseThrow();
        if (type.kind() == guru.interlis.model.SymbolKind.ASSOCIATION) {
            storeLink(relations.standalone(handle, object.data()));
        }
        for (var field : object.data().values().entrySet()) {
            context.cancellation().throwIfCancellationRequested();
            if (type.slots().stream().anyMatch(slot -> slot.symbol().equals(field.getKey()))) {
                continue;
            }
            var link = relations.embedded(handle, type, field.getKey(), field.getValue(), basket.event());
            link.ifPresent(embedded -> {
                storeLink(embedded);
                embeddedTypes.add(embedded.association());
                if (basket.selected()) {
                    selectedEmbeddedTypes.add(embedded.association());
                }
            });
            if (link.isEmpty() && (field.getValue() instanceof TransferValue.Reference
                    || field.getValue() instanceof TransferValue.Structured
                    || field.getValue() instanceof TransferValue.Malformed)) {
                // The embedding may be ambiguous, but the owning object and its role slot are known.
                if (plan.symbol(field.getKey().symbol()).orElseThrow() instanceof RoleSymbol role) {
                    groups.markIncomplete(role.id(), List.of(handle));
                }
            }
            if (basket.selected() && field.getValue() instanceof TransferValue.Reference reference) {
                var path = List.<DataLocation.Step>of(new DataLocation.Slot(field.getKey()));
                if (link.isEmpty()) {
                    var role = plan.symbol(field.getKey().symbol()).orElseThrow();
                    report.referenceResult(object, role, () -> location(context, path), ReferenceResolver.Missing.OPEN);
                } else {
                    for (var endpoint : link.orElseThrow().endpoints()) {
                        if (endpoint.supplied().orElse(null) instanceof TransferValue.Reference) {
                            var role = (RoleSymbol) plan.symbol(endpoint.role().symbol()).orElseThrow();
                            resolve(context, reference, role, role.targetRoots(), role.external(), path);
                        }
                    }
                }
            } else if (basket.selected() && field.getValue() instanceof TransferValue.Malformed) {
                var role = plan.symbol(field.getKey().symbol()).orElseThrow();
                report.referenceResult(object, role, () -> location(context, List.of(new DataLocation.Slot(field.getKey()))),
                        ReferenceResolver.Missing.OPEN);
            }
        }
    }

    Set<SymbolRef> populationTypes(Set<SymbolRef> objectTypes, boolean selected) {
        var associations = selected ? selectedEmbeddedTypes : embeddedTypes;
        if (associations.isEmpty()) {
            return objectTypes;
        }
        var types = new HashSet<>(objectTypes);
        types.addAll(associations);
        return types;
    }

    boolean hasEmbeddedCandidates(Set<SymbolRef> types) {
        return !java.util.Collections.disjoint(embeddedTypes, types);
    }

    void forLinks(CancellationToken cancellation, Consumer<RelationProjector.Link> consumer) {
        try (var cursor = links.scan(new byte[0], Optional.empty())) {
            for (var next = cursor.next(); next.isPresent(); next = cursor.next()) {
                cancellation.throwIfCancellationRequested();
                consumer.accept(codec.decodeLink(next.orElseThrow().value()));
            }
        }
    }

    private void storeLink(RelationProjector.Link link) {
        byte[] key = java.nio.ByteBuffer.allocate(Long.BYTES).putLong(++linkOrdinal).array();
        links.put(key, codec.encodeLink(link));
    }

    private final class Traversal {
        private final ArrayDeque<Frame<?>> pending = new ArrayDeque<>();
        private final ArrayList<DataLocation.Step> path = new ArrayList<>();

        void check(Context context) {
            fields(context, context.object().data());
            while (!pending.isEmpty()) {
                var frame = pending.peek();
                // A child extends the path until its parent resumes at the next sibling.
                while (path.size() > frame.depth()) {
                    path.removeLast();
                }
                if (!frame.advance()) {
                    pending.pop();
                }
            }
        }

        private <T> void visit(Iterator<T> children, Consumer<T> accept) {
            pending.push(new Frame<>(path.size(), children, accept));
        }

        private void fields(Context context, TransferValue.Structured structured) {
            var descriptor = plan.transferPlan().object(structured.type()).orElseThrow();
            visit(structured.values().entrySet().iterator(), entry -> {
                context.cancellation().throwIfCancellationRequested();
                var field = entry.getKey();
                if ((entry.getValue() instanceof TransferValue.Reference || entry.getValue() instanceof TransferValue.Malformed)
                        && descriptor.slots().stream().noneMatch(slot -> slot.symbol().equals(field))) {
                    return;
                }
                var symbol = plan.symbol(field.symbol()).orElseThrow();
                var attribute = descriptor.slots().stream().filter(slot -> slot.symbol().equals(field))
                        .filter(AttributeSlot.class::isInstance).map(AttributeSlot.class::cast).findFirst();
                var type = attribute.flatMap(slot -> plan.effectiveType(slot.declaredType().type()));
                path.add(new DataLocation.Slot(field));
                value(context, entry.getValue(), symbol, type);
            });
        }

        private void value(Context context, TransferValue value, Symbol slot, Optional<TypeDescriptor> type) {
            context.cancellation().throwIfCancellationRequested();
            switch (value) {
                case TransferValue.Reference reference -> {
                    if (slot instanceof RoleSymbol role) {
                        resolve(context, reference, slot, role.targetRoots(), role.external(), path);
                    } else if (type.orElse(null) instanceof ReferenceType target) {
                        resolve(context, reference, slot, target.targetRoots(), target.external(), path);
                    }
                }
                case TransferGeometry _, TransferValue.InvalidGeometry _ -> {
                    if (type.orElse(null) instanceof GeometryType curve && curve.lineAttributes().isPresent()) {
                        var roots = curve.lineAttributes().stream().toList();
                        ValuePath parent = null;
                        for (var step : path) {
                            parent = new ValuePath(parent, step);
                        }
                        var lines = GeometryRules.lineAttributes(value, parent,
                                context.cancellation()::throwIfCancellationRequested);
                        visit(lines.iterator(), line -> {
                            var child = plan.object(line.value().type());
                            if (child != null && plan.assignable(roots, child)) {
                                var steps = ValuePath.steps(line.path());
                                for (int i = path.size(); i < steps.size(); i++) {
                                    path.add(steps.get(i));
                                }
                                fields(context, line.value());
                            }
                        });
                    }
                }
                case TransferValue.Malformed ignored -> {
                    if (slot instanceof RoleSymbol || type.orElse(null) instanceof ReferenceType) {
                        report.referenceResult(context.object(), slot, () -> location(context, path), ReferenceResolver.Missing.OPEN);
                    }
                }
                case TransferValue.Structured structured -> fields(context, structured);
                case TransferValue.Repeated repeated -> {
                    var element = type.filter(CollectionType.class::isInstance).map(CollectionType.class::cast)
                            .flatMap(collection -> plan.effectiveType(collection.elementType()));
                    var children = repeated.values().listIterator();
                    visit(children, child -> {
                        path.add(new DataLocation.Index(children.nextIndex()));
                        value(context, child, slot, element);
                    });
                }
                default -> { }
            }
        }

        private record Frame<T>(int depth, Iterator<T> children, Consumer<T> accept) {
            boolean advance() {
                if (!children.hasNext()) {
                    return false;
                }
                accept.accept(children.next());
                return true;
            }
        }
    }

    private void resolve(Context context, TransferValue.Reference reference, Symbol slot, List<SymbolId> roots,
                         boolean external, List<DataLocation.Step> path) {
        var basket = context.basket();
        var result = resolver.resolve(basket, reference, roots, external);
        if (result == ReferenceResolver.Missing.OPEN && (!external || closedDelivery)
                && metadata.basketClosed(basket.handle().ordinal())) {
            result = ReferenceResolver.Missing.CLOSED;
        }
        report.referenceResult(context.object(), slot, () -> location(context, path), result);
    }

    private static DataLocation location(Context context, List<DataLocation.Step> path) {
        var id = context.object().identity();
        return new DataLocation(id.source().or(() -> context.basket().input().header().source()),
                id.currentBasket(), id.tid(), id.oid(), Optional.of(context.object().type()), path);
    }

    private record Context(DatasetMetadata.Basket basket, TransferObject object, CancellationToken cancellation) { }
}
