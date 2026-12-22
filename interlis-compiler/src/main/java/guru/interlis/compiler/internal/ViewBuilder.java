package guru.interlis.compiler.internal;

import guru.interlis.model.*;
import guru.interlis.syntax.*;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** View construction within one run using the shared type, path and reference binders. */
final class ViewBuilder {
    private final SemanticGraphRead.Symbols state;
    private final SemanticWork work;
    private final IndexedDeclarations index;
    private final SemanticDiagnostics diagnostics;
    private final NameResolver resolver;
    private final ReferenceBindings references;
    private final InheritanceBindings inheritance;
    private final ExpressionBindings expressions;
    private final TypeBindings typeBindings;
    private final ObjectPathBindings paths;
    private final StructureBindings structures;
    private final TopicBindings topics;
    private final LineForms lineForms;
    private final Function<DeclInfo, Symbol> ensureSymbol;
    private final Function<DeclInfo, SymbolHeader> symbolHeader;
    private final Predicate<SymbolId> buildingAssociation;
    private final Map<String, SegmentContextualizer> segmentContexts = new HashMap<>();
    /** Semantic roles of wrappers created below; these are not source names. */
    enum GeometryElementRole { LINE_GEOMETRY, SURFACE_EDGE, SURFACE_BOUNDARY }
    record GeometryContext(GeometryType geometry, SegmentContextualizer segments) {}
    private final Map<SymbolId, GeometryContext> geometryContexts = new LinkedHashMap<>();
    private final Map<SegmentContextualizer, EnumMap<GeometryElementRole, SymbolId>> geometryWrappers = new LinkedHashMap<>();

    GeometryContext geometryContext(SymbolId symbol) { return geometryContexts.get(symbol); }

    Map<GeometryElementRole, SymbolId> geometryWrappers(GeometryContext context) {
        var values = geometryWrappers.get(context.segments());
        return values == null ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(values));
    }

    private void registerGeometryElement(SymbolId symbol, GeometryType geometry,
            SegmentContextualizer segments, GeometryElementRole role) {
        var binding = new GeometryContext(geometry, segments);
        geometryContexts.put(symbol, binding);
        var structure = (StructureSymbol)state.symbol(symbol);
        for (SymbolId member : structure.members()) geometryContexts.put(member, binding);
        for (SymbolId constraint : structure.constraints()) geometryContexts.put(constraint, binding);
        for (SymbolId copied : segments.contextualSymbols().values()) geometryContexts.put(copied, binding);
        geometryWrappers.computeIfAbsent(segments, ignored -> new EnumMap<>(GeometryElementRole.class)).put(role, symbol);
    }
    private final Map<SymbolId, SymbolId> projections = new LinkedHashMap<>();
    private final Map<SymbolId, ViewSymbol.Inspection> inspections = new LinkedHashMap<>();
    private final Map<SymbolId, SymbolId> inspectedTargets = new LinkedHashMap<>();
    private final Map<SymbolId, Set<SymbolId>> factorSources = new LinkedHashMap<>();
    private final Map<SymbolId, Set<SymbolId>> buildingNullableBases = new HashMap<>();
    private final Set<SymbolId> building = new HashSet<>();
    private final Map<SymbolId, List<SymbolId>> members = new LinkedHashMap<>();

    ViewBuilder(SemanticGraphRead.Symbols state,
                SemanticWork work,
                IndexedDeclarations index,
                SemanticDiagnostics diagnostics,
                NameResolver resolver,
                ReferenceBindings references,
                InheritanceBindings inheritance,
                ExpressionBindings expressions,
                TypeBindings typeBindings,
                ObjectPathBindings paths,
                StructureBindings structures,
                TopicBindings topics,
                LineForms lineForms,
                Function<DeclInfo, Symbol> ensureSymbol,
                Function<DeclInfo, SymbolHeader> symbolHeader,
                Predicate<SymbolId> buildingAssociation) {
        this.state = state;
        this.work = work;
        this.index = index;
        this.diagnostics = diagnostics;
        this.resolver = resolver;
        this.references = references;
        this.inheritance = inheritance;
        this.expressions = expressions;
        this.typeBindings = typeBindings;
        this.paths = paths;
        this.structures = structures;
        this.topics = topics;
        this.lineForms = lineForms;
        this.ensureSymbol = ensureSymbol;
        this.symbolHeader = symbolHeader;
        this.buildingAssociation = buildingAssociation;
    }

    void contextualMembers(SymbolId owner, List<SymbolId> attributes) { members.put(owner, List.copyOf(attributes)); }

    ViewSymbol.Base projectionBase(SymbolId view) { return (ViewSymbol.Base)state.symbol(projections.get(view)); }

    ViewSymbol.Inspection inspection(SymbolId view) { return inspections.get(view); }
    SymbolId basisTarget(ViewSymbol.Base base) { return inspectedTargets.getOrDefault(base.id(), base.target()); }

    Optional<SymbolId> member(SymbolId owner, String name) {
        return members.getOrDefault(owner, List.of()).stream()
                .filter(id -> state.symbol(id).name().value().equals(name)).findFirst();
    }

    Symbol buildBase(DeclInfo decl) {
        NameSyntax targetName = (NameSyntax) decl.syntax();
        var ownerSyntax = index.byId(decl.owner().orElseThrow()).orElseThrow().syntax();
        var resolution = resolver.resolve(decl.id(), targetName,
                Set.of(SymbolKind.CLASS, SymbolKind.STRUCTURE, SymbolKind.ASSOCIATION, SymbolKind.VIEW), false);
        boolean wrongAssociationBasis = ownerSyntax instanceof AssociationDeclarationSyntax
                && resolution.target().flatMap(index::byId).filter(target -> target.kind() != SymbolKind.VIEW).isPresent();
        boolean cyclic = resolution.target().filter(target -> building.contains(target) || buildingAssociation.test(target))
                .isPresent();
        if (resolution.target().isEmpty() || wrongAssociationBasis || cyclic) {
            if (wrongAssociationBasis)
                diagnostics.emitRule(decl, "DERIVED FROM requires a view", "ASSOCIATION_VIEW_BASE", targetName.range());
            else if (cyclic)
                diagnostics.emitRule(decl, "cyclic view formation", "VIEW_CYCLE", targetName.range());
            else diagnostics.unresolved(targetName);
            if (resolution.status() == NameResolver.Status.AMBIGUOUS) {
                references.recordResolution(decl, targetName, resolution, ReferenceUsage.EXPRESSION);
            }
            // An invalid basis remains explicitly unsupported in partial analysis.
            return new UnsupportedSymbol(new SymbolHeader(decl.id(), SymbolKind.UNSUPPORTED,
                    DeclaredName.declared(decl.name()), decl.owner(), decl.order(), decl.origin(), decl.nameRange(),
                    decl.language(), Documentation.empty(), MetaAttributeSet.empty(), Set.of(), List.of()), "VIEW_BASE", targetName.text());
        }
        SymbolId target = resolution.target().orElseThrow();
        DeclInfo targetDecl = index.byId(target).orElseThrow();
        ensureSymbol.apply(targetDecl);
        references.recordReference(decl, targetName, target, ReferenceUsage.EXPRESSION);
        boolean nullable = ownerSyntax instanceof ViewDeclarationSyntax syntax && syntax.formation().stream().flatMap(f -> f.bases().stream())
                .anyMatch(b -> b.target().range().equals(targetName.range()) && b.orNull());
        return new ViewSymbol.Base(symbolHeader.apply(decl), target, nullable);
    }

    ViewSymbol build(DeclInfo decl) {
        var syntax = (ViewDeclarationSyntax) decl.syntax();
        if (!building.add(decl.id())) {
            diagnostics.emitRule(decl, "cyclic view inheritance", "VIEW_CYCLE");
            inheritance.markIncompleteMembers(decl.id());
            return new ViewSymbol(symbolHeader.apply(decl), Optional.empty(), Optional.empty(), List.of(), List.of(), List.of(), List.of(), List.of());
        }
        try {
            List<SymbolId> bases = new ArrayList<>();
            List<SymbolId> formationBases = new ArrayList<>();
            List<SymbolId> result = new ArrayList<>();
            List<ExpressionId> selections = new ArrayList<>();
            List<ViewSymbol.BaseExtension> extensionsByBase = new ArrayList<>();
            Optional<SymbolId> parent = Optional.empty();
            Optional<ViewSymbol.Formation> formation = Optional.empty();
            if (syntax.baseView().isPresent() || syntax.modifiers().contains(Modifier.EXTENDED)) {
                var name = syntax.baseView().orElse(null);
                if (name == null) {
                    parent = inheritance.baseTopicMember(decl.id(), decl.name(), Set.of(SymbolKind.VIEW));
                } else {
                    if (syntax.modifiers().contains(Modifier.EXTENDED))
                        diagnostics.emitRule(decl, "EXTENDED and EXTENDS cannot be combined in one declaration",
                                "EXTENDED_EXPLICIT_BASE");
                    var resolution = resolver.resolve(decl.id(), name, Set.of(SymbolKind.VIEW), false);
                    parent = resolution.target();
                    references.recordResolution(decl, name, resolution, ReferenceUsage.BASE_TYPE);
                }
                if (parent.isEmpty()) { if (name != null) diagnostics.unresolved(name); else diagnostics.emitRule(decl, "EXTENDED view needs an inherited view", "EXTENDED_BASE"); }
                else {
                    var base = (ViewSymbol) ensureSymbol.apply(index.byId(parent.orElseThrow()).orElseThrow());
                    inheritance.bindBase(decl.id(), base.id());
                    if (base.header().has(Modifier.FINAL)) diagnostics.emitRule(decl, "cannot extend FINAL view", "VIEW_FINAL");
                    bases.addAll(base.bases()); result.addAll(base.members()); selections.addAll(base.selections()); extensionsByBase.addAll(base.baseExtensions()); formation = base.formation();
                    if (formation.orElse(null) instanceof ViewSymbol.Projection projected) projections.put(decl.id(), projected.base());
                    if (formation.orElse(null) instanceof ViewSymbol.Inspection inspected) inspections.put(decl.id(), inspected);
                }
            }
            members.put(decl.id(), result);
            for (DeclInfo child : index.children(decl.id())) if (child.kind() == SymbolKind.VIEW_BASE) {
                work.checkpoint();
                var bound = ensureSymbol.apply(child);
                if (bound instanceof ViewSymbol.Base) {
                    if (syntax.formation().stream().flatMap(f -> f.bases().stream()).anyMatch(b -> b.target() == child.syntax())) formationBases.add(child.id());
                    if (bases.stream().anyMatch(id -> state.symbol(id).name().equals(bound.name())))
                        diagnostics.emitRule(child, "duplicate view basis", "VIEW_ALIAS_CONFLICT");
                    bases.add(child.id());
                }
            }
            // Basis aliases participate in paths even before a ViewSymbol is published.
            List<SymbolId> scope = new ArrayList<>(bases); scope.addAll(result); members.put(decl.id(), scope);
            for (var extension : syntax.baseExtensions()) {
                var baseId = member(decl.id(), extension.base().text());
                if (baseId.isEmpty() || !(state.symbol(baseId.orElseThrow()) instanceof ViewSymbol.Base original)) {
                    diagnostics.unresolved(extension.base()); continue;
                }
                references.recordReference(decl, extension.base(), original.id(), ReferenceUsage.EXPRESSION);
                List<SymbolId> extensions = new ArrayList<>();
                for (var candidate : extension.extensions()) {
                    var local = member(decl.id(), candidate.alias().text());
                    if (local.isEmpty() || !(state.symbol(local.orElseThrow()) instanceof ViewSymbol.Base target)) continue;
                    SymbolId current = target.target(); Set<SymbolId> seen = new HashSet<>();
                    while (current != null && !current.equals(original.target()) && seen.add(current)) {
                        work.checkpoint(); current = inheritance.objectInheritanceBase(current).orElse(null);
                    }
                    if (current == null || !current.equals(original.target()))
                        diagnostics.emitRule(decl, "view base extension must specialize its base", "VIEW_BASE_EXTENSION");
                    extensions.add(target.id());
                }
                extensionsByBase.add(new ViewSymbol.BaseExtension(original.id(), extensions));
            }
            var nullableBases = nullableBases(bases, extensionsByBase);
            if (!nullableBases.isEmpty()) buildingNullableBases.put(decl.id(), nullableBases);
            if (parent.isPresent() && syntax.formation().isPresent()) diagnostics.emitRule(decl, "extended view cannot change formation", "VIEW_FORMATION_OVERRIDE");
            if (syntax.formation().isPresent()) {
                var f = syntax.formation().orElseThrow();
                if (!formationBases.isEmpty()) {
                    switch (f.kind()) {
                        case PROJECTION -> {
                            formation = Optional.of(new ViewSymbol.Projection(formationBases.getFirst()));
                            projections.put(decl.id(), formationBases.getFirst());
                        }
                        case JOIN -> formation = Optional.of(new ViewSymbol.Join(formationBases));
                        case UNION -> formation = Optional.of(new ViewSymbol.Union(formationBases));
                        case AGGREGATION -> {
                            List<ExpressionId> equal = new ArrayList<>();
                            for (var path : f.paths()) equal.add(expressions.buildExpression(path, decl.id()).id());
                            formation = Optional.of(new ViewSymbol.Aggregation(formationBases.getFirst(), equal));
                            var basis = (ViewSymbol.Base)state.symbol(formationBases.getFirst());
                            TypeId element = typeBindings.nextTypeId();
                            typeBindings.defineType(new StructureValueType(element, decl.origin(), Optional.of(basis.target()), List.of()));
                            TypeId bag = typeBindings.nextTypeId();
                            typeBindings.defineType(new CollectionType(bag, decl.origin(), CollectionKind.BAG,
                                    new Cardinality(java.math.BigInteger.ZERO, new CardinalityUpper.Unbounded()), element));
                            SymbolId aggregateId = new SymbolId(decl.id().value() + ":AGGREGATES");
                            var h = new SymbolHeader(aggregateId, SymbolKind.ATTRIBUTE, DeclaredName.synthetic("AGGREGATES"),
                                    Optional.of(decl.id()), 0, new Origin.DerivedOrigin(basis.id(), DerivationKind.ALIAS), Optional.empty(),
                                    decl.language(), Documentation.empty(), MetaAttributeSet.empty(), Set.of(Modifier.TRANSIENT), List.of());
                            state.defineSymbol(new AttributeSymbol(h, bag, false, true, false, false, Optional.empty(), List.of()));
                            typeBindings.bindDeclaredType(aggregateId, bag); scope.add(aggregateId);
                        }
                        case INSPECTION, AREA_INSPECTION -> {
                            if (f.paths().isEmpty()) break;
                            var basis = (ViewSymbol.Base)state.symbol(formationBases.getFirst());
                            var bound = bindInspection(decl, basis.target(), f.paths().getFirst(),
                                    f.kind() == ViewDeclarationSyntax.FormationKind.AREA_INSPECTION);
                            if (bound != null) {
                                var inspected = new ViewSymbol.Inspection(basis.id(), bound.path(), bound.element(), bound.parent(), bound.area());
                                inspectedTargets.put(basis.id(), bound.element()); inspections.put(decl.id(), inspected); formation = Optional.of(inspected);
                            }
                        }
                    }
                }
            } else if (parent.isEmpty()) diagnostics.emitRule(decl, "view needs a formation or inherited view", "VIEW_FORMATION");
            for (var item : syntax.members()) {
                work.checkpoint();
                if (item instanceof ViewDeclarationSyntax.AllOf all) {
                    if (formation.orElse(null) instanceof ViewSymbol.Union
                            || formation.orElse(null) instanceof ViewSymbol.Inspection inherited && inherited.area()
                            || syntax.formation().map(f -> f.kind() == ViewDeclarationSyntax.FormationKind.AREA_INSPECTION).orElse(false))
                        diagnostics.emitRule(decl, "ALL OF is not allowed in UNION or AREA INSPECTION", "VIEW_ALL_OF");
                    var base = member(decl.id(), all.base().text()).map(state::symbol).orElse(null);
                    if (!(base instanceof ViewSymbol.Base basis)) { diagnostics.unresolved(all.base()); continue; }
                    references.recordReference(decl, all.base(), basis.nameRange().isPresent() ? basis.id() : basis.target(), ReferenceUsage.EXPRESSION);
                    List<SymbolId> inherited;
                    if (state.symbol(basisTarget(basis)) instanceof ViewSymbol view) inherited = view.members();
                    else {
                        index.byId(basisTarget(basis)).ifPresent(inheritance::collectEffective);
                        inherited = state.effectiveMembers(basisTarget(basis)).stream().map(EffectiveMember::declaredSymbol).toList();
                    }
                    for (SymbolId id : inherited) {
                        work.checkpoint();
                        var original = state.symbol(id);
                        if (!(original instanceof AttributeSymbol)
                                && !(original instanceof RoleSymbol && decl.language() == LanguageVersion.ILI24)) continue;
                        var copyId = new SymbolId(decl.id().value() + ":all:" + basis.id().value() + ":" + id.value());
                        if (state.hasSymbol(copyId)) {
                            diagnostics.emitRule(decl, "duplicate view attribute or basis name", "VIEW_ATTRIBUTE_DUPLICATE");
                            continue;
                        }
                        AttributeSymbol copy;
                        if (original instanceof RoleSymbol role) {
                            copy = copyRole(decl, basis, all, role, copyId, result.size(), nullableBases.contains(basis.id()));
                        } else {
                            var attribute = (AttributeSymbol) original;
                            var h = new SymbolHeader(copyId, SymbolKind.ATTRIBUTE, attribute.name(), Optional.of(decl.id()), result.size(),
                                    new Origin.DerivedOrigin(id, DerivationKind.ALIAS), Optional.empty(), decl.language(),
                                    attribute.header().documentation(), attribute.header().metaAttributes(), attribute.header().modifiers(), List.of());
                            var expressionId = new ExpressionId(copyId.value() + ":expression");
                            expressions.defineExpression(new PathExpression(expressionId, attribute.declaredType(), ExpressionTypeState.RESOLVED,
                                    all.base().range(), List.of(), copiedPath(decl.id(), basis,
                                            new PathStep.AttributeStep(attribute.name().value(), attribute.id(), all.base().range()),
                                            attribute.declaredType(), paths.attributeCardinality(id,
                                                    typeBindings.effectiveDescriptor(attribute.declaredType())), nullableBases.contains(basis.id()))));
                            copy = new AttributeSymbol(h, attribute.declaredType(), attribute.mandatory() && !nullableBases.contains(basis.id()),
                                    attribute.transientAttribute(), attribute.continuous(), attribute.subdivision(), Optional.empty(), List.of(expressionId));
                        }
                        state.defineSymbol(copy);
                        typeBindings.bindDeclaredType(copy.id(), copy.declaredType());
                        add(decl, copy, result, scope);
                    }
                } else {
                    var attributeSyntax = ((ViewDeclarationSyntax.Attribute)item).declaration();
                    var child = index.children(decl.id()).stream().filter(d -> d.syntax() == attributeSyntax).findFirst().orElseThrow();
                    var attribute = (AttributeSymbol) ensureSymbol.apply(child);
                    var previous = result.stream().filter(id -> state.symbol(id).name().equals(attribute.name())).findFirst();
                    if (previous.isPresent() && attribute.header().has(Modifier.EXTENDED)) {
                        var old = (AttributeSymbol)state.symbol(previous.orElseThrow());
                        if (old.owner().filter(decl.id()::equals).isPresent())
                            diagnostics.emitRule(child, "EXTENDED requires an inherited attribute", "EXTENDED_BASE");
                        inheritance.validateAttributeOverrideProperties(child, attribute, old);
                        if (inheritance.isFinalDeclaration(old.id())) diagnostics.emitRule(child, "cannot override FINAL attribute", "VIEW_FINAL");
                        if (!typeBindings.assignable(attribute.declaredType(), old.declaredType()))
                            diagnostics.emitRule(child, "view override must specialize the inherited type", "VIEW_ATTRIBUTE_TYPE");
                        result.set(result.indexOf(old.id()), attribute.id()); scope.remove(old.id()); scope.add(attribute.id());
                        state.replaceSymbol(inheritance.withAttributeOverride(child, attribute, old.id()));
                    } else {
                        if (attribute.header().has(Modifier.EXTENDED))
                            diagnostics.emitRule(child, "EXTENDED attribute needs an inherited member", "EXTENDED_BASE");
                        add(decl, attribute, result, scope);
                    }
                }
            }
            for (var selection : syntax.selections()) {
                var expression = expressions.buildBooleanExpression(selection, decl.id()); selections.add(expression.id());
                if (!expression.error() && !typeBindings.isBoolean(expression.typeId()))
                    diagnostics.emitTypeMismatch(decl.sourceId(), selection.range(), typeBindings.typeName(expression.typeId()), "BOOLEAN");
            }
            List<SymbolId> constraints = new ArrayList<>();
            for (var child : index.children(decl.id())) if (child.kind() == SymbolKind.CONSTRAINT) { ensureSymbol.apply(child); constraints.add(child.id()); }
            boolean concrete = !decl.modifiers().contains(Modifier.ABSTRACT);
            Set<ExpressionId> checkedConcrete = concrete ? new HashSet<>() : Set.of();
            if (concrete) {
                selections.forEach(id -> validateConcreteExpression(decl, id, checkedConcrete));
                if (formation.orElse(null) instanceof ViewSymbol.Aggregation aggregation)
                    aggregation.equal().forEach(id -> validateConcreteExpression(decl, id, checkedConcrete));
                validateConcreteConstraints(decl, constraints, checkedConcrete);
                Set<SymbolId> seenParents = new HashSet<>();
                for (var current = parent.orElse(null); current != null && seenParents.add(current)
                        && state.symbol(current) instanceof ViewSymbol base;
                     current = base.baseView().orElse(null)) {
                    work.checkpoint();
                    validateConcreteConstraints(decl, base.constraints(), checkedConcrete);
                }
            }
            var union = formation.orElse(null) instanceof ViewSymbol.Union u ? u : null;
            List<EffectiveMember> effective = new ArrayList<>();
            for (var id : result) {
                var attribute = (AttributeSymbol) state.symbol(id);
                if (concrete && attribute.header().has(Modifier.ABSTRACT))
                    diagnostics.emitRule(decl, "concrete view contains abstract attribute", "VIEW_ABSTRACT_ATTRIBUTE");
                boolean checkMandatory = attribute.mandatory() && (!nullableBases.isEmpty() || union != null);
                var derivations = concrete || checkMandatory
                        ? effectiveDerivations(attribute) : List.<ExpressionId>of();
                if (checkMandatory) {
                    if (union != null && !usedBases(derivations, Set.of()).containsAll(union.bases()))
                        diagnostics.emitRule(decl, "mandatory union attribute needs every basis", "VIEW_UNION_ATTRIBUTE");
                    if (!nullableBases.isEmpty() && !Collections.disjoint(usedBases(derivations, nullableBases), nullableBases))
                        diagnostics.emitRule(decl, "mandatory view attribute uses a possibly absent basis", "VIEW_NULLABLE_ATTRIBUTE");
                }
                if (concrete)
                    for (var expression : derivations) validateConcreteExpression(decl, expression, checkedConcrete);
                boolean local = attribute.owner().filter(decl.id()::equals).isPresent();
                List<SymbolId> path = new ArrayList<>();
                if (!local && parent.isPresent()) {
                    state.effectiveMembers(parent.orElseThrow()).stream()
                            .filter(member -> member.declaredSymbol().equals(id)).findFirst()
                            .ifPresent(member -> path.addAll(member.inheritancePath()));
                }
                path.add(decl.id());
                effective.add(new EffectiveMember(id, decl.id(), path, effective.size(),
                        local ? (attribute.overrides().isPresent() ? EffectiveMemberOrigin.OVERRIDDEN : EffectiveMemberOrigin.LOCAL)
                                : EffectiveMemberOrigin.INHERITED, attribute.overrides().isPresent()));
            }
            if ((syntax.baseView().isPresent() || syntax.modifiers().contains(Modifier.EXTENDED))
                    && (parent.isEmpty() || inheritance.hasIncompleteMembers(parent.orElseThrow()))) {
                inheritance.markIncompleteMembers(decl.id());
            }
            inheritance.setEffectiveMembers(decl.id(), List.copyOf(effective));
            return new ViewSymbol(symbolHeader.apply(decl), parent, formation, bases, extensionsByBase, selections, result, constraints);
        } finally {
            buildingNullableBases.remove(decl.id());
            building.remove(decl.id());
        }
    }

    boolean isNullableBase(SymbolId view, SymbolId base) {
        if (state.symbol(view) instanceof ViewSymbol declaration) {
            return nullableBases(declaration.bases(), declaration.baseExtensions()).contains(base);
        }
        return buildingNullableBases.getOrDefault(view, Set.of()).contains(base)
                || state.symbol(base) instanceof ViewSymbol.Base basis && basis.orNull();
    }

    private Set<SymbolId> nullableBases(List<SymbolId> bases, List<ViewSymbol.BaseExtension> extensions) {
        Set<SymbolId> nullable = new HashSet<>();
        for (var id : bases) {
            work.checkpoint();
            if (state.symbol(id) instanceof ViewSymbol.Base basis && basis.orNull()) nullable.add(id);
        }
        if (extensions.isEmpty()) return nullable;
        // Same-target aliases inherit their base's presence. A narrower target
        // may be absent even when that base row exists.
        Map<SymbolId, SymbolId> sameTargetAliases = new LinkedHashMap<>();
        for (var extension : extensions) {
            var original = (ViewSymbol.Base) state.symbol(extension.base());
            for (var id : extension.extensions()) {
                work.checkpoint();
                var alias = (ViewSymbol.Base) state.symbol(id);
                if (alias.target().equals(original.target())) sameTargetAliases.put(id, original.id());
                else nullable.add(id);
            }
        }
        for (var id : sameTargetAliases.keySet()) {
            Set<SymbolId> seen = new HashSet<>();
            for (var current = id; current != null && seen.add(current); current = sameTargetAliases.get(current)) {
                work.checkpoint();
                if (nullable.contains(current)) { nullable.add(id); break; }
            }
        }
        return nullable;
    }

    private void validateConcreteConstraints(DeclInfo owner, List<SymbolId> constraints, Set<ExpressionId> seen) {
        for (var id : constraints) {
            work.checkpoint();
            if (state.symbol(id) instanceof ConstraintSymbol constraint)
                ConstraintBindings.forEachExpression(constraint.definition(), expression -> validateConcreteExpression(owner, expression, seen));
        }
    }

    /** Inherited alternatives precede local alternatives; the public override chain retains both. */
    private List<ExpressionId> effectiveDerivations(AttributeSymbol attribute) {
        List<AttributeSymbol> chain = new ArrayList<>();
        Set<SymbolId> seen = new HashSet<>();
        while (attribute != null && seen.add(attribute.id())) {
            work.checkpoint(); chain.add(attribute);
            attribute = attribute.overrides().map(state::symbol).filter(AttributeSymbol.class::isInstance)
                    .map(AttributeSymbol.class::cast).orElse(null);
        }
        List<ExpressionId> result = new ArrayList<>();
        for (int i = chain.size() - 1; i >= 0; i--) result.addAll(chain.get(i).derivations());
        return result;
    }

    /** 2.4 ALL OF also expands owned association roles as ordinary derived
     * attributes. Their value is one participant of this basis row, irrespective
     * of the relationship cardinality. The source role stays reachable through
     * both origin and path; optional joins do not promise a mandatory value. */
    private AttributeSymbol copyRole(DeclInfo owner, ViewSymbol.Base basis, ViewDeclarationSyntax.AllOf all,
            RoleSymbol role, SymbolId id, int position, boolean nullable) {
        var type=paths.roleValueType(role,owner.id(),all.base().range());
        var modifiers=new HashSet<>(role.header().modifiers());modifiers.retainAll(Set.of(Modifier.ABSTRACT,Modifier.FINAL));
        var header=new SymbolHeader(id,SymbolKind.ATTRIBUTE,role.name(),Optional.of(owner.id()),position,
                new Origin.DerivedOrigin(role.id(),DerivationKind.ALIAS),Optional.empty(),owner.language(),
                role.header().documentation(),role.header().metaAttributes(),modifiers,List.of());
        var expressionId=new ExpressionId(id.value()+":expression");
        expressions.defineExpression(new PathExpression(expressionId,type,ExpressionTypeState.RESOLVED,all.base().range(),List.of(),
                copiedPath(owner.id(), basis, new PathStep.RoleStep(role.name().value(), role.id(), all.base().range()),
                        type, Cardinality.exactly(1), nullable)));
        return new AttributeSymbol(header,type,false,false,false,false,Optional.empty(),List.of(expressionId));
    }

    record Inspected(ExpressionId path, SymbolId element, SymbolId parent, boolean area) {}

    /** The same decomposition binding is used by view formations and factors. */
    Inspected bindInspection(DeclInfo decl, SymbolId source, PathExpressionSyntax path, boolean area) {
        var expression = paths.inspectionPath(path, decl.id(), source);
        if (expression.error()) return null;
        TypeDescriptor descriptor = typeBindings.effectiveDescriptor(expression.typeId());
        SymbolId parent = source;
        if (path.segments().size() > 1) {
            var prefix = new PathExpressionSyntax(path.id(), path.range(), path.segments().subList(0, path.segments().size()-1));
            var result = paths.inspectionPath(prefix, decl.id(), source);
            if (result.error()) return null;
            var type = typeBindings.effectiveDescriptor(result.typeId());
            if (type instanceof CollectionType c) type = typeBindings.effectiveDescriptor(c.elementType());
            if (type instanceof StructureValueType st) parent = structures.target(st);
            else if (type instanceof GeometryType geometry) parent = geometryElement(decl, geometry, false);
        }
        SymbolId element = null;
        if (descriptor instanceof CollectionType collection) descriptor = typeBindings.effectiveDescriptor(collection.elementType());
        if (descriptor instanceof StructureValueType structure && !area) element = structures.target(structure);
        else if (descriptor instanceof GeometryType geometry) {
            if (!area || geometry.geometryKind() == GeometryKind.AREA || geometry.geometryKind() == GeometryKind.MULTIAREA)
                element = geometryElement(decl, geometry, area);
        }
        if (element == null) {
            diagnostics.emitRule(decl, "inspection requires a structure/geometry attribute, AREA requires an area", "VIEW_INSPECTION_TYPE");
            return null;
        }
        return new Inspected(expression.id(), element, parent, area);
    }

    ExpressionBindings.ExpressionResult factor(ExpressionId id, InspectionExpressionSyntax syntax, SymbolId owner) {
        DeclInfo decl = index.byId(owner).orElseThrow();
        Optional<SymbolId> view = Optional.empty(); SymbolId source = null; Inspected inspected = null;
        if (syntax.view().isPresent()) {
            var name = syntax.view().orElseThrow();
            var resolution = resolver.resolve(owner, name, Set.of(SymbolKind.VIEW), false);
            if (resolution.target().isEmpty()) {
                diagnostics.unresolved(name);
                if (resolution.status() == NameResolver.Status.AMBIGUOUS) {
                    references.recordResolution(decl, name, resolution, ReferenceUsage.EXPRESSION);
                }
            } else {
                var target = resolution.target().orElseThrow();
                references.recordReference(decl, name, target, ReferenceUsage.EXPRESSION);
                if (building.contains(target)) diagnostics.emitRule(decl, "cyclic inspection factor", "VIEW_CYCLE");
                else {
                    var bound = (ViewSymbol)ensureSymbol.apply(index.byId(target).orElseThrow());
                    if (bound.formation().orElse(null) instanceof ViewSymbol.Inspection i) {
                        view = Optional.of(target); source = ((ViewSymbol.Base)state.symbol(i.base())).target();
                        inspected = new Inspected(i.path(), i.element(), i.parent(), i.area());
                    }
                }
            }
        } else {
            var f = syntax.formation().orElseThrow(); var name = f.bases().getFirst().target();
            var resolution = resolver.resolve(owner, name, Set.of(SymbolKind.CLASS, SymbolKind.STRUCTURE, SymbolKind.VIEW, SymbolKind.ASSOCIATION), false);
            if (resolution.target().isEmpty()) {
                diagnostics.unresolved(name);
                if (resolution.status() == NameResolver.Status.AMBIGUOUS) {
                    references.recordResolution(decl, name, resolution, ReferenceUsage.EXPRESSION);
                }
            } else {
                source = resolution.target().orElseThrow();
                references.recordReference(decl, name, source, ReferenceUsage.EXPRESSION);
                if (building.contains(source)) diagnostics.emitRule(decl, "cyclic inspection factor", "VIEW_CYCLE");
                else {
                    if (index.byId(source).orElseThrow().kind() == SymbolKind.VIEW)
                        ensureSymbol.apply(index.byId(source).orElseThrow());
                    inspected = bindInspection(decl, source, f.paths().getFirst(), f.kind() == ViewDeclarationSyntax.FormationKind.AREA_INSPECTION);
                }
            }
        }
        var restriction = syntax.restriction().map(r -> expressions.buildExpression(r, owner));
        if (inspected == null) {
            var diagnostic = diagnostics.emitRule(decl, "factor requires a bound inspection", "INSPECTION_FACTOR_TARGET");
            TypeId type = typeBindings.nextTypeId(); typeBindings.defineType(new ErrorType(type, new Origin.DeclaredOrigin(syntax.range()), List.of(diagnostic)));
            expressions.defineExpression(new ErrorExpression(id, type, ExpressionTypeState.ERROR, syntax.range(), restriction.stream().map(ExpressionBindings.ExpressionResult::id).toList(), List.of(diagnostic)));
            return new ExpressionBindings.ExpressionResult(id, type, true);
        }
        factorSources.computeIfAbsent(decl.id(), ignored -> new LinkedHashSet<>()).add(view.orElse(source));
        boolean error = restriction.map(ExpressionBindings.ExpressionResult::error).orElse(false);
        if (restriction.isPresent() && !error) {
            TypeId expected = typeBindings.nextTypeId();
            typeBindings.defineType(new ObjectArgumentType(expected, decl.origin(), Optional.of(source), List.of(), false));
            if (!typeBindings.assignable(restriction.orElseThrow().typeId(), expected)) {
                diagnostics.emitRule(decl, "inspection restriction requires one object specializing its source", "INSPECTION_FACTOR_RESTRICTION");
                error = true;
            }
        }
        TypeId element = typeBindings.nextTypeId(); typeBindings.defineType(new StructureValueType(element, decl.origin(), Optional.of(inspected.element()), List.of()));
        TypeId bag = typeBindings.nextTypeId(); typeBindings.defineType(new CollectionType(bag, decl.origin(), CollectionKind.BAG, Cardinality.unboundedFrom(0), element));
        expressions.defineExpression(new InspectionExpression(id, bag, error ? ExpressionTypeState.ERROR : ExpressionTypeState.RESOLVED,
                syntax.range(), view, source, inspected.element(), inspected.path(), restriction.map(ExpressionBindings.ExpressionResult::id), inspected.area()));
        return new ExpressionBindings.ExpressionResult(id, bag, error);
    }

    private ObjectPath copiedPath(SymbolId view, ViewSymbol.Base basis, PathStep member,
                                  TypeId result, Cardinality cardinality, boolean nullable) {
        var target = basisTarget(basis);
        var range = member.range();
        var input = paths.objectPathType(view, range);
        var intermediate = paths.objectPathType(target, range);
        return new ObjectPath(List.of(new PathStep.ViewBaseStep(basis.id(), target, range), member),
                List.of(new ObjectPath.StepValue(input, intermediate, Cardinality.of(nullable ? 0 : 1, 1)),
                        new ObjectPath.StepValue(intermediate, result, cardinality)));
    }

    private void requireDependency(DeclInfo decl, SymbolId source) {
        SymbolId topic = paths.scopeRoot(decl.id()), target = paths.scopeRoot(source);
        if (index.byId(topic).map(d -> d.kind() == SymbolKind.TOPIC).orElse(false)
                && index.byId(target).map(d -> d.kind() == SymbolKind.TOPIC).orElse(false)
                && !topics.isTopicSubtype(topic, target) && !topics.topicDependencies(topic).contains(target))
            diagnostics.emitRule(decl, "inspection source topic requires DEPENDS ON", "VIEW_TOPIC_DEPENDENCY");
    }

    private void add(DeclInfo owner, AttributeSymbol attribute, List<SymbolId> result, List<SymbolId> scope) {
        if (scope.stream().anyMatch(id -> state.symbol(id).name().equals(attribute.name())))
            diagnostics.emitRule(owner, "duplicate view attribute or basis name", "VIEW_ATTRIBUTE_DUPLICATE");
        result.add(attribute.id()); scope.add(attribute.id());
    }

    SymbolId geometryElement(DeclInfo owner, GeometryType geometry, boolean area) {
        TypeId vertex = geometry.vertexDomain().map(id -> {
            index.byId(id).ifPresent(ensureSymbol::apply); return state.declaredType(id);
        }).orElse(null);
        if (vertex == null) {
            diagnostics.emitUnsupported(owner.sourceId(), owner.syntax().range(), "INSPECTION_GEOMETRY_VERTEX", "geometry inspection needs a bound vertex type");
            return syntheticStructure(owner, geometry, "LineSegment", Map.of());
        }
        var context = segmentContexts.computeIfAbsent(owner.id().value() + ":" + geometry.id().value(),
                key -> new SegmentContextualizer(state, work, index, this, owner, geometry, inheritance, typeBindings, expressions, lineForms, ensureSymbol));
        var segment = context.symbol(lineForms.predefined(owner, "INTERLIS.LineSegment", Set.of(SymbolKind.STRUCTURE)).orElseThrow());
        var start = context.symbol(lineForms.predefined(owner, "INTERLIS.StartSegment", Set.of(SymbolKind.STRUCTURE)).orElseThrow());
        TypeId segments = collection(owner, segment);
        var lineGeometry = syntheticStructure(owner, geometry, "LineGeometry", Map.of("Segments", segments));
        lineForms.startConstraint(owner, lineGeometry, segment, start, owner.syntax().range());
        registerGeometryElement(lineGeometry, geometry, context, GeometryElementRole.LINE_GEOMETRY);
        if (geometry.geometryKind() == GeometryKind.POLYLINE || geometry.geometryKind() == GeometryKind.MULTIPOLYLINE) return lineGeometry;
        TypeId polyline = typeBindings.nextTypeId();
        typeBindings.defineType(new GeometryType(polyline, geometry.origin(), GeometryKind.POLYLINE, geometry.lineForms(), geometry.vertexDomain(), geometry.lineAttributes(), true, geometry.withoutOverlaps(), geometry.overlap()));
        Map<String, TypeId> fields = new LinkedHashMap<>(); fields.put("Geometry", polyline);
        if (owner.language() == LanguageVersion.ILI23) {
            TypeId lineAttrs = typeBindings.nextTypeId();
            if (geometry.lineAttributes().isPresent()) {
                SymbolId target = geometry.lineAttributes().orElseThrow(); index.byId(target).ifPresent(ensureSymbol::apply);
                typeBindings.defineType(new StructureValueType(lineAttrs, geometry.origin(), Optional.of(target), List.of()));
            } else typeBindings.defineType(new GenericType(lineAttrs, geometry.origin(), "ANYSTRUCTURE"));
            fields.put("LineAttrs", lineAttrs);
        }
        var edge = syntheticStructure(owner, geometry, "SurfaceEdge", fields);
        registerGeometryElement(edge, geometry, context, GeometryElementRole.SURFACE_EDGE);
        if (area) return edge;
        var boundary = syntheticStructure(owner, geometry, "SurfaceBoundary", Map.of("Lines", collection(owner, edge)));
        registerGeometryElement(boundary, geometry, context, GeometryElementRole.SURFACE_BOUNDARY);
        return boundary;
    }

    private TypeId collection(DeclInfo owner, SymbolId structure) {
        TypeId element = typeBindings.nextTypeId(); typeBindings.defineType(new StructureValueType(element, owner.origin(), Optional.of(structure), List.of()));
        TypeId list = typeBindings.nextTypeId(); typeBindings.defineType(new CollectionType(list, owner.origin(), CollectionKind.LIST,
                Cardinality.unboundedFrom(0), element)); return list;
    }

    private SymbolId syntheticStructure(DeclInfo owner, GeometryType geometry, String name, Map<String, TypeId> fields) {
        SymbolId id = new SymbolId(owner.id().value() + ":inspection:" + geometry.id().value() + ":" + name);
        if (state.hasSymbol(id)) return id;
        var canonical = lineForms.predefined(owner, "INTERLIS." + name, Set.of(SymbolKind.STRUCTURE)).orElseThrow();
        var header = new SymbolHeader(id, SymbolKind.STRUCTURE, DeclaredName.synthetic(name), Optional.of(owner.id()), 0,
                new Origin.DerivedOrigin(canonical, DerivationKind.CONTEXTUALIZATION), Optional.empty(), owner.language(),
                Documentation.empty(), MetaAttributeSet.empty(), Set.of(), List.of());
        List<SymbolId> attributes = new ArrayList<>(); List<EffectiveMember> effective = new ArrayList<>();
        for (var field : fields.entrySet()) {
            SymbolId attr = new SymbolId(id.value() + ":" + field.getKey());
            var template = (StructureSymbol)state.symbol(canonical);
            var original = template.members().stream().filter(member -> state.symbol(member).name().value().equals(field.getKey())).findFirst().orElseThrow();
            var h = new SymbolHeader(attr, SymbolKind.ATTRIBUTE, DeclaredName.synthetic(field.getKey()), Optional.of(id), attributes.size(),
                    new Origin.DerivedOrigin(original, DerivationKind.CONTEXTUALIZATION), Optional.empty(), owner.language(), Documentation.empty(), MetaAttributeSet.empty(), Set.of(), List.of());
            state.defineSymbol(new AttributeSymbol(h, field.getValue(), field.getKey().equals("SegmentEndPoint") || field.getKey().equals("ArcPoint"), false, false, false, Optional.empty(), List.of()));
            typeBindings.bindDeclaredType(attr, field.getValue()); attributes.add(attr);
            effective.add(new EffectiveMember(attr, id, List.of(id), effective.size(), EffectiveMemberOrigin.LOCAL, false));
        }
        members.put(id, attributes); inheritance.setEffectiveMembers(id, effective);
        state.defineSymbol(new StructureSymbol(header, Optional.empty(), attributes, List.of())); return id;
    }

    private Set<SymbolId> usedBases(List<ExpressionId> derivations, Set<SymbolId> nullableBases) {
        boolean nullableDependencies = !nullableBases.isEmpty();
        Set<ExpressionId> withoutDefinedAlternative = nullableDependencies ? new HashSet<>() : Set.of();
        if (nullableDependencies && hasDefinedAlternative(derivations, nullableBases, withoutDefinedAlternative)) return Set.of();
        Set<SymbolId> bases = new HashSet<>();
        Set<ExpressionId> seen = new HashSet<>();
        var pending = new ArrayDeque<>(derivations);
        while (!pending.isEmpty()) {
            var id = pending.removeFirst();
            if (!seen.add(id)) continue;
            work.checkpoint();
            var expression = state.expression(id);
            if (nullableDependencies && expression instanceof DefinedExpression) continue;
            if (expression instanceof PathExpression path) {
                boolean onViewRow = nullableDependencies;
                for (var step : path.path().steps()) {
                    work.checkpoint();
                    if (step instanceof PathStep.ViewBaseStep base) bases.add(base.base());
                    if (onViewRow && step instanceof PathStep.AttributeStep field
                            && state.symbol(field.target()) instanceof AttributeSymbol attribute
                            && isViewAttribute(attribute)) {
                        var alternatives = effectiveDerivations(attribute);
                        if (!hasDefinedAlternative(alternatives, nullableBases, withoutDefinedAlternative))
                            pending.addAll(alternatives);
                    }
                    onViewRow &= step instanceof PathStep.ThisStep;
                }
            }
            if (expression instanceof FunctionCallExpression call)
                call.argumentPaths().values().forEach(path -> path.binding().ifPresent(pending::addLast));
            pending.addAll(expression.children());
        }
        return bases;
    }

    private boolean isViewAttribute(AttributeSymbol attribute) {
        return attribute.owner().flatMap(index::byId).filter(owner -> owner.kind() == SymbolKind.VIEW).isPresent();
    }

    private boolean hasDefinedAlternative(List<ExpressionId> derivations, Set<SymbolId> nullableBases,
                                          Set<ExpressionId> withoutDefinedAlternative) {
        // The last defined alternative wins. A guaranteed value anywhere in
        // the chain means the result cannot depend on an optional basis.
        var pending = new ArrayDeque<>(derivations);
        Set<ExpressionId> seen = new HashSet<>();
        alternatives:
        while (!pending.isEmpty()) {
            var id = pending.removeFirst();
            if (withoutDefinedAlternative.contains(id) || !seen.add(id)) continue;
            work.checkpoint();
            var expression = state.expression(id);
            if (expression == null || expression.typeState() != ExpressionTypeState.RESOLVED) continue;
            if (expression instanceof ConstantExpression || expression instanceof DefinedExpression) return true;
            if (expression instanceof LiteralExpression literal
                    && (literal.literalKind() == LiteralKind.NUMBER
                        || state.type(literal.typeId()) instanceof TextType text && text.maxLength().orElse(0) > 0))
                return true;
            if (!(expression instanceof PathExpression path)) continue;
            var steps = path.path().steps();
            AttributeSymbol local = null;
            boolean onViewRow = true;
            boolean hasAttribute = false;
            for (int i = 0; i < steps.size(); i++) {
                work.checkpoint();
                var step = steps.get(i);
                if (step instanceof PathStep.ThisStep) continue;
                if (step instanceof PathStep.ViewBaseStep base && onViewRow && !nullableBases.contains(base.base())) {
                    onViewRow = false;
                    continue;
                }
                if (!(step instanceof PathStep.AttributeStep field)
                        || !(state.symbol(field.target()) instanceof AttributeSymbol attribute)) continue alternatives;
                // Only embedded single structures guarantee the next object.
                if (i + 1 < steps.size()
                        && !(typeBindings.effectiveDescriptor(attribute.declaredType()) instanceof StructureValueType))
                    continue alternatives;
                if (onViewRow && isViewAttribute(attribute)) local = attribute;
                else if (!attribute.mandatory()) continue alternatives;
                onViewRow = false;
                hasAttribute = true;
            }
            if (!hasAttribute) continue;
            if (local == null) return true;
            pending.addAll(effectiveDerivations(local));
        }
        // A failed search rules out each reachable alternative examined here.
        withoutDefinedAlternative.addAll(seen);
        return false;
    }

    private void validateConcreteExpression(DeclInfo owner, ExpressionId id, Set<ExpressionId> seen) {
        if (!seen.add(id)) return;
        work.checkpoint(); var expression = state.expression(id);
        if (expression instanceof PathExpression path) for (var step : path.path().steps()) {
            if (!(step instanceof PathStep.AttributeStep attribute)) continue;
            // A role path can reach a declared member before its owning class is built.
            // Generated ALL OF attributes, on the other hand, only exist in the graph.
            var member = state.symbol(attribute.target());
            boolean isAbstract = member != null ? member.header().has(Modifier.ABSTRACT)
                    : index.byId(attribute.target()).orElseThrow().modifiers().contains(Modifier.ABSTRACT);
            if (isAbstract) {
                diagnostics.emitRule(owner, "concrete view refers to an abstract attribute", "VIEW_ABSTRACT_ATTRIBUTE");
            }
        }
        if(expression instanceof FunctionCallExpression call)call.argumentPaths().values().forEach(p->p.binding().ifPresent(binding->validateConcreteExpression(owner,binding,seen)));
        expression.children().forEach(child -> validateConcreteExpression(owner, child, seen));
    }

    void validateDependencies() {
        for (var use : factorSources.entrySet()) {
            work.checkpoint();
            var decl = index.byId(use.getKey()).orElseThrow();
            for (var target : use.getValue()) { work.checkpoint(); requireDependency(decl, target); }
        }
        for (Symbol symbol : state.symbolsInBuildOrder()) if (symbol instanceof ViewSymbol view) {
            var decl = index.byId(view.id()).orElseThrow();
            SymbolId topic = paths.scopeRoot(view.id());
            if (!(state.symbol(topic) instanceof TopicSymbol)) continue;
            for (var id : view.bases()) {
                var base = (ViewSymbol.Base)state.symbol(id);
                SymbolId target = paths.scopeRoot(base.target());
                if (state.symbol(target) instanceof TopicSymbol && !topics.isTopicSubtype(topic, target)
                        && !topics.topicDependencies(topic).contains(target))
                    diagnostics.emitRule(decl, "view basis topic requires DEPENDS ON", "VIEW_TOPIC_DEPENDENCY");
            }
        }
    }
}
