package guru.interlis.transfer;

import guru.interlis.model.CardinalityUpper;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.Modifier;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.OidRule;
import guru.interlis.model.OidType;
import guru.interlis.model.SchemaFingerprint;
import guru.interlis.model.SnapshotId;
import guru.interlis.model.SnapshotMismatchException;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.model.TypeRef;
import guru.interlis.model.query.QueryResult;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Immutable neutral transfer vocabulary derived from one checked schema snapshot.
 * Lists preserve plan order. Lookups reject handles from other snapshots.
 */
public final class TransferPlan {
    private final CompiledSchema schema;
    private final List<SymbolRef> roots;
    private final List<ModelDescriptor> models;
    private final List<TopicDescriptor> topics;
    private final List<ObjectDescriptor> objects;
    private final Map<SymbolRef, ModelDescriptor> modelsBySymbol;
    private final Map<SymbolRef, TopicDescriptor> topicsBySymbol;
    private final Map<SymbolRef, ObjectDescriptor> objectsBySymbol;
    private final Map<SymbolId, SymbolId> originals;

    TransferPlan(CompiledSchema schema, List<SymbolRef> roots, List<ModelDescriptor> models, List<TopicDescriptor> topics,
                 List<ObjectDescriptor> objects, Map<SymbolId, SymbolId> originals) {
        this.schema = schema;
        this.roots = List.copyOf(roots);
        this.models = List.copyOf(models);
        this.topics = List.copyOf(topics);
        this.objects = List.copyOf(objects);
        modelsBySymbol = index(this.models, ModelDescriptor::symbol);
        topicsBySymbol = index(this.topics, TopicDescriptor::symbol);
        objectsBySymbol = index(this.objects, ObjectDescriptor::symbol);
        this.originals = Map.copyOf(originals);
    }

    /** Returns the original non-null, immutable checked schema used for this projection. */
    public CompiledSchema schema() {
        return schema;
    }

    /** Returns the snapshot to which the plan and its handles belong. */
    public SnapshotId snapshotId() {
        return schema.snapshotId();
    }

    /** Returns the fingerprint of the checked schema used for projection. */
    public SchemaFingerprint schemaFingerprint() {
        return schema.fingerprint();
    }

    /** Returns the immutable transfer root model references in schema order. */
    public List<SymbolRef> rootModels() {
        return roots;
    }

    /**
     * Returns the immutable set of the supplied plan models and their transitive
     * resolved imports present in this plan. Order is unspecified.
     * @throws SnapshotMismatchException if a root belongs to another snapshot
     * @throws IllegalArgumentException if a root is absent from this plan
     */
    public Set<SymbolRef> modelImportClosure(Set<SymbolRef> roots) {
        var covered = new HashSet<SymbolRef>();
        var remaining = new ArrayDeque<>(roots);
        while (!remaining.isEmpty()) {
            SymbolRef ref = remaining.removeFirst();
            if (model(ref).isEmpty()) {
                throw new IllegalArgumentException("Model is absent from the transfer plan");
            }
            if (covered.add(ref) && symbol(ref).known().orElseThrow() instanceof ModelSymbol model) {
                model.imports().forEach(imported -> imported.targetModel()
                        .map(id -> new SymbolRef(snapshotId(), id))
                        .filter(modelsBySymbol::containsKey)
                        .ifPresent(remaining::addLast));
            }
        }
        return Set.copyOf(covered);
    }

    /** Returns the immutable model descriptors in plan order. */
    public List<ModelDescriptor> models() {
        return models;
    }

    /** Returns the immutable topic descriptors in plan order. */
    public List<TopicDescriptor> topics() {
        return topics;
    }

    /** Returns the immutable object type descriptors in plan order. */
    public List<ObjectDescriptor> objects() {
        return objects;
    }

    /**
     * Returns the canonical original of a translated declaration in this plan.
     * An unmapped reference is returned unchanged.
     * @param ref nonnull reference from this snapshot
     * @return nonnull reference from the same snapshot, independent of the selected naming mode
     * @throws SnapshotMismatchException if the reference belongs to another snapshot
     */
    public SymbolRef canonicalSymbol(SymbolRef ref) {
        checkSnapshot(ref.snapshot());
        var original = originals.get(ref.symbol());
        return original == null ? ref : new SymbolRef(ref.snapshot(), original);
    }

    /**
     * Finds a model declaration in this plan.
     * @param ref model reference from this snapshot
     * @return descriptor, or empty for a reference absent from the model index
     * @throws SnapshotMismatchException if the reference belongs to a different snapshot
     */
    public Optional<ModelDescriptor> model(SymbolRef ref) {
        checkSnapshot(ref.snapshot());
        return Optional.ofNullable(modelsBySymbol.get(ref));
    }

    /**
     * Finds a topic declaration in this plan.
     * @param ref topic reference from this snapshot
     * @return descriptor, or empty for a reference absent from the topic index
     * @throws SnapshotMismatchException if the reference belongs to a different snapshot
     */
    public Optional<TopicDescriptor> topic(SymbolRef ref) {
        checkSnapshot(ref.snapshot());
        return Optional.ofNullable(topicsBySymbol.get(ref));
    }

    /**
     * Finds a class, structure or association declaration in this plan.
     * @param ref object type reference from this snapshot
     * @return descriptor, or empty for a reference absent from the object type index
     * @throws SnapshotMismatchException if the reference belongs to a different snapshot
     */
    public Optional<ObjectDescriptor> object(SymbolRef ref) {
        checkSnapshot(ref.snapshot());
        return Optional.ofNullable(objectsBySymbol.get(ref));
    }

    /** The effective roles selecting the participant that carries an embedded
     * link and its opposite, plus the root role that supplies the wire field.
     * All descriptors are immutable and belong to this plan's snapshot. */
    public record EmbeddedAssociation(ObjectDescriptor association, RoleSlot owner, RoleSlot opposite,
                                      RoleSlot rootOpposite) {
        public EmbeddedAssociation {
            Objects.requireNonNull(association, "association");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(opposite, "opposite");
            Objects.requireNonNull(rootOpposite, "rootOpposite");
        }
    }

    /**
     * Finds the placement of an embedded association for the common XTF
     * 2.3/2.4 profile. Empty for a standalone association or an absent or
     * non-association handle. The owner is chosen on the root declaration
     * and the returned roles retain their effective IDs and slot order.
     * @throws SnapshotMismatchException if the reference belongs to another snapshot
     */
    public Optional<EmbeddedAssociation> embeddedAssociation(SymbolRef ref) {
        var association = object(ref).orElse(null);
        if (association == null || association.kind() != SymbolKind.ASSOCIATION || associationHasTid(association)) {
            return Optional.empty();
        }
        var root = association;
        while (root.baseType().isPresent()) root = object(root.baseType().orElseThrow()).orElseThrow();
        var rootRoles = roles(root);
        var effective = roles(association);
        if (rootRoles.size() != 2 || effective.size() != 2) {
            return Optional.empty();
        }
        boolean firstMany = many(rootRoles.get(0));
        boolean secondMany = many(rootRoles.get(1));
        if (firstMany && secondMany) {
            return Optional.empty();
        }
        int owner = firstMany ? 0 : 1;
        if (!local(root, rootRoles.get(owner))) {
            if (firstMany || secondMany || !local(root, rootRoles.getFirst())) {
                return Optional.empty();
            }
            owner = 0;
        }
        int opposite = 1 - owner;
        return Optional.of(new EmbeddedAssociation(association, effective.get(owner), effective.get(opposite), rootRoles.get(opposite)));
    }

    private boolean local(ObjectDescriptor association, RoleSlot role) {
        return role.role().targets().stream().allMatch(target ->
                object(new SymbolRef(snapshotId(), target.base()))
                        .filter(object -> object.topic().equals(association.topic())).isPresent());
    }

    private static boolean many(RoleSlot role) {
        return !(role.role().cardinality().upper() instanceof CardinalityUpper.Finite finite)
                || finite.value().compareTo(BigInteger.ONE) > 0;
    }

    private static List<RoleSlot> roles(ObjectDescriptor association) {
        return association.slots().stream().filter(RoleSlot.class::isInstance).map(RoleSlot.class::cast).toList();
    }

    /** Whether an association's own rules require a transfer identifier.
     * The descriptor must belong to this plan's snapshot. */
    public boolean associationHasTid(ObjectDescriptor association) {
        checkSnapshot(association.symbol().snapshot());
        if (!association.oidRules().isEmpty()) {
            return association.oidRules().stream().anyMatch(rule -> !rule.basket() && rule.domain().isPresent());
        }
        for (var current = association; current != null;
             current = current.baseType().flatMap(this::object).orElse(null)) {
            if (current.modifiers().contains(Modifier.OID)) return true;
        }
        return false;
    }

    /**
     * Resolves the OID rule for a class or link occurring in the supplied topic.
     * Both descriptors must belong to this plan, and the topic must admit the
     * occurrence. Class rules take precedence over the topic's object default.
     * A link uses its own bound rule. The result preserves the rule's origin,
     * including explicit NO OID. It is empty when no rule applies.
     * @throws SnapshotMismatchException if either descriptor is from another snapshot
     */
    public Optional<OidRule> objectOidRule(ObjectDescriptor object, TopicDescriptor topic) {
        checkSnapshot(object.symbol().snapshot());
        checkSnapshot(topic.symbol().snapshot());
        var rules = object.oidRules();
        if (rules.isEmpty() && object.kind() == SymbolKind.CLASS) {
            rules = topic.oidRules();
        }
        for (var rule : rules) {
            if (!rule.basket()) return Optional.of(rule);
        }
        return Optional.empty();
    }

    /**
     * Whether a bound rule from this plan assigns a stable identity space.
     * Explicit NO OID and the effective predefined NOOID domain are unstable.
     * An abstract ANYOID rule still requires a stable identity in a concrete specialization.
     */
    public boolean hasStableOid(OidRule rule) {
        var graph = schema.semanticGraph();
        return rule.domain().flatMap(graph::effectiveType).flatMap(type -> graph.type(type.effectiveType()))
                .filter(type -> type instanceof OidType oid && !oid.isNoOid()).isPresent();
    }

    /**
     * Resolves a type in the plan's checked schema.
     * @param ref type reference from this snapshot
     * @return type or the schema query's typed rejection
     * @throws SnapshotMismatchException if the reference belongs to a different snapshot
     */
    public QueryResult<TypeDescriptor> type(TypeRef ref) {
        checkSnapshot(ref.snapshot());
        return schema.queries().type(ref);
    }

    /**
     * Resolves a symbol in the plan's checked schema, including predefined symbols.
     * @param ref symbol reference from this snapshot
     * @return symbol or the schema query's typed rejection
     * @throws SnapshotMismatchException if the reference belongs to a different snapshot
     */
    public QueryResult<Symbol> symbol(SymbolRef ref) {
        checkSnapshot(ref.snapshot());
        return schema.queries().symbol(ref);
    }

    private <T> Map<SymbolRef, T> index(List<T> descriptors, Function<T, SymbolRef> reference) {
        return descriptors.stream().collect(Collectors.toUnmodifiableMap(descriptor -> {
            SymbolRef ref = reference.apply(descriptor);
            checkSnapshot(ref.snapshot());
            return ref;
        }, Function.identity()));
    }

    private void checkSnapshot(SnapshotId actual) {
        if (!snapshotId().equals(actual)) {
            throw new SnapshotMismatchException(snapshotId(), actual);
        }
    }
}
