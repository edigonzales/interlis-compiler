package guru.interlis.compiler.internal;

import guru.interlis.diagnostics.DiagnosticArgument;
import guru.interlis.diagnostics.DiagnosticCode;
import guru.interlis.diagnostics.DiagnosticDraft;
import guru.interlis.diagnostics.DiagnosticId;
import guru.interlis.diagnostics.Phase;
import guru.interlis.diagnostics.RelatedLocation;
import guru.interlis.diagnostics.Severity;
import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.ClassValueType;
import guru.interlis.model.CollectionType;
import guru.interlis.model.CoordinateType;
import guru.interlis.model.DecimalLiteral;
import guru.interlis.model.DeclaredName;
import guru.interlis.model.Documentation;
import guru.interlis.model.DomainReferenceType;
import guru.interlis.model.DomainSymbol;
import guru.interlis.model.EffectiveType;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.EnumerationValue;
import guru.interlis.model.ErrorType;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.GenericType;
import guru.interlis.model.GeometryType;
import guru.interlis.model.MetaAttributeSet;
import guru.interlis.model.Modifier;
import guru.interlis.model.NumericRange;
import guru.interlis.model.NumericType;
import guru.interlis.model.Origin;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.ReferenceUsage;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolHeader;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.TextKind;
import guru.interlis.model.TextType;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.model.TypeId;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRange;
import guru.interlis.syntax.AlignmentTypeSyntax;
import guru.interlis.syntax.AttributeDeclarationSyntax;
import guru.interlis.syntax.BlackboxTypeSyntax;
import guru.interlis.syntax.BooleanTypeSyntax;
import guru.interlis.syntax.ClassValueTypeSyntax;
import guru.interlis.syntax.CollectionTypeSyntax;
import guru.interlis.syntax.CoordinateTypeSyntax;
import guru.interlis.syntax.DomainDeclarationSyntax;
import guru.interlis.syntax.DomainReferenceSyntax;
import guru.interlis.syntax.EnumTreeValueSyntax;
import guru.interlis.syntax.EnumerationTypeSyntax;
import guru.interlis.syntax.FormattedTypeSyntax;
import guru.interlis.syntax.FunctionDeclarationSyntax;
import guru.interlis.syntax.GenericTypeSyntax;
import guru.interlis.syntax.LineTypeSyntax;
import guru.interlis.syntax.NumericTypeSyntax;
import guru.interlis.syntax.OidTypeSyntax;
import guru.interlis.syntax.ReferenceTypeSyntax;
import guru.interlis.syntax.TemporalTypeSyntax;
import guru.interlis.syntax.TextTypeSyntax;
import guru.interlis.syntax.TypeSyntax;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Binds declared types on demand and completes their effective descriptors. */
final class TypeBindings {
    private final SemanticGraphRead.Types state;
    private final SemanticWork work;
    private final IndexedDeclarations index;
    private final SemanticDiagnostics diagnostics;
    private final UnitBindings units;
    private final NameBindings names;
    private final InheritanceBindings inheritance;
    private final LineForms lineForms;
    private final ObjectPathBindings paths;
    private final Supplier<ExpressionBindings> expressions;
    private final PredefinedTemporal temporal;
    private final StructureBindings structures;
    private final MetadataBindings metadata;
    private final ReferenceBindings references;
    private final FormattedTypeBindings formats;
    private final Supplier<DeclarationBindings> declarations;
    private final Consumer<DomainSymbol> definePredefinedDomain;
    private final Set<SymbolId> resolvingDomainTypes = new LinkedHashSet<>();
    private final Set<SymbolId> resolvingAttributeTypes = new HashSet<>();
    private final Map<guru.interlis.model.AttributePathType.Argument, TypeId> functionArgumentTypes = new LinkedHashMap<>();
    private final Set<guru.interlis.model.AttributePathType.Argument> resolvingFunctionArguments = new HashSet<>();
    private final Map<SymbolId, List<ExpressionId>> inferredDerivations = new LinkedHashMap<>();
    private final Map<guru.interlis.model.LanguageVersion,TypeId> booleanTypes = new java.util.EnumMap<>(guru.interlis.model.LanguageVersion.class);

    TypeBindings(SemanticGraphRead.Types state,
                 SemanticWork work,
                 IndexedDeclarations index,
                 SemanticDiagnostics diagnostics,
                 UnitBindings units,
                 NameBindings names,
                 InheritanceBindings inheritance,
                 LineForms lineForms,
                 ObjectPathBindings paths,
                 Supplier<ExpressionBindings> expressions,
                 PredefinedTemporal temporal,
                 StructureBindings structures,
                 MetadataBindings metadata,
                 ReferenceBindings references,
                 FormattedTypeBindings formats,
                 Supplier<DeclarationBindings> declarations,
                 Consumer<DomainSymbol> definePredefinedDomain) {
        this.state = state;
        this.work = work;
        this.index = index;
        this.diagnostics = diagnostics;
        this.units = units;
        this.names = names;
        this.inheritance = inheritance;
        this.lineForms = lineForms;
        this.paths = paths;
        this.expressions = expressions;
        this.temporal = temporal;
        this.structures = structures;
        this.metadata = metadata;
        this.references = references;
        this.formats = formats;
        this.declarations = declarations;
        this.definePredefinedDomain = definePredefinedDomain;
    }

    guru.interlis.model.TypeRelation extension(TypeDescriptor derived, TypeDescriptor base, guru.interlis.model.LanguageVersion language) {
        return guru.interlis.model.internal.TypeCompatibility.extend(derived,base,language,this::effectiveDescriptor,
                state::baseOf,id->effectiveDescriptor(state.declaredType(id)),units::extensionUnit);
    }

    TypeId functionArgumentType(DeclInfo function, int position) {
        var key = new guru.interlis.model.AttributePathType.Argument(function.id(), position);
        TypeId bound = functionArgumentTypes.get(key);
        if (bound != null) return bound;
        if (!resolvingFunctionArguments.add(key)) {
            TypeId error = nextTypeId();
            state.defineType(new ErrorType(error, function.origin(), List.of(diagnostics.emitRule(function,
                    "cyclic attribute-path argument dependency", "FUNCTION_ARGUMENT_CYCLE"))));
            return error;
        }
        var syntax = (FunctionDeclarationSyntax) function.syntax();
        TypeId type = buildType(syntax.parameters().get(position).type(), function.id(), function.sourceId());
        functionArgumentTypes.put(key, type); resolvingFunctionArguments.remove(key);
        return type;
    }

    /** Bind the base chain before completing descriptors and leave constraint binding to declarations. */
    TypeId domainType(DeclInfo declaration) {
        TypeId existing = state.declaredType(declaration.id());
        if (existing != null) return existing;
        var pending = new ArrayDeque<DomainFrame>();
        try {
            DeclInfo current = declaration;
            while (current != null && state.declaredType(current.id()) == null) {
                work.checkpoint();
                if (resolvingDomainTypes.contains(current.id())) {
                    TypeId error = nextTypeId();
                    state.defineType(new ErrorType(error, current.origin(),
                            List.of(diagnostics.emitRule(current, "cyclic domain type dependency", "DOMAIN_TYPE_CYCLE",
                                    domainCycleLocations(current.id())))));
                    state.bindDeclaredType(current.id(), error);
                    break;
                }
                DeclInfo owner = current;
                var syntax = (DomainDeclarationSyntax) owner.syntax();
                var base = syntax.baseDomain().flatMap(name -> names.bindTarget(owner, name,
                        Set.of(SymbolKind.DOMAIN), ReferenceUsage.BASE_TYPE, new ArrayList<>()));
                pending.push(new DomainFrame(owner, base));
                resolvingDomainTypes.add(owner.id());
                base.ifPresent(id -> inheritance.bindBase(owner.id(), id));
                current = base.flatMap(index::byId).orElse(null);
            }
            while (!pending.isEmpty()) {
                work.checkpoint();
                var frame = pending.peek();
                finishDomainType(frame.declaration(), frame.base());
                resolvingDomainTypes.remove(pending.pop().declaration().id());
            }
            return state.declaredType(declaration.id());
        } finally {
            while (!pending.isEmpty()) resolvingDomainTypes.remove(pending.pop().declaration().id());
        }
    }

    private List<RelatedLocation> domainCycleLocations(SymbolId start) {
        var locations = new ArrayList<RelatedLocation>();
        boolean inCycle = false;
        for (SymbolId id : resolvingDomainTypes) {
            work.checkpoint();
            if (id.equals(start)) inCycle = true;
            if (inCycle) locations.add(domainCycleLocation(id));
        }
        locations.add(domainCycleLocation(start));
        return locations;
    }

    private RelatedLocation domainCycleLocation(SymbolId id) {
        var declaration = index.byId(id).orElseThrow();
        return new RelatedLocation(
                declaration.nameRange().orElseGet(() -> declaration.syntax().range()),
                "diagnostic.related.cycleMember",
                List.of(new DiagnosticArgument.IdentifierArgument("name", declaration.name())));
    }

    private record DomainFrame(DeclInfo declaration, Optional<SymbolId> base) { }

    private void finishDomainType(DeclInfo decl, Optional<SymbolId> base) {
        var syntax = (DomainDeclarationSyntax) decl.syntax();
        if (base.filter(inheritance::isFinalDeclaration).isPresent()) {
            diagnostics.emitRule(decl, "cannot extend FINAL domain", "DOMAIN_FINAL");
        }
        TypeDescriptor inherited = base.map(state::declaredType).map(this::effectiveDescriptor).orElse(null);
        TypeId type;
        if (syntax.type() instanceof GenericTypeSyntax generic && "INHERITED".equals(generic.name()) && base.isPresent()) {
            type = nextTypeId();
            state.defineType(new DomainReferenceType(type, new Origin.DeclaredOrigin(syntax.type().range()), base.orElseThrow()));
        } else type = buildType(syntax.type(), decl.id(), decl.sourceId(), inherited);
        if (effectiveDescriptor(type) instanceof NumericType numeric && inherited instanceof NumericType parent) {
            var relation = units.numericExtension(numeric, parent, decl.language());
            if (relation.decision() == guru.interlis.model.RelationDecision.DISALLOWED)
                diagnostics.emitRule(decl, "numeric type does not specialize its base: " + relation.reason(), relation.reason().startsWith("numeric-unit") || relation.reason().contains("unit-") ? "NUMERIC_UNIT_EXTENSION" : "NUMERIC_EXTENSION");
        }
        // Re-entry during type construction may already have bound the cycle error.
        TypeId assigned = state.declaredType(decl.id());
        if (assigned == null) {
            state.bindDeclaredType(decl.id(), type);
        } else if (!(state.type(assigned) instanceof ErrorType error && error.origin().equals(decl.origin()))) {
            throw new IllegalStateException("Domain type already bound: " + decl.id());
        }
        if (syntax.type() instanceof EnumerationTypeSyntax enumeration) {
            if (base.isPresent() && inherited == null) diagnostics.emitRule(decl, "enumeration base must already be defined", "ENUM_BASE");
            state.replaceType(effectiveEnumeration(type, enumeration, inherited, decl));
        }
        TypeDescriptor own=effectiveDescriptor(type);
        if(inherited!=null && !(inherited instanceof NumericType && own instanceof NumericType)
                && !(inherited instanceof guru.interlis.model.OidType)
                && !(own instanceof ErrorType) && !(inherited instanceof ErrorType)) {
            var relation=extension(own,inherited,decl.language());
            if(relation.decision()==guru.interlis.model.RelationDecision.DISALLOWED) {
                String reason = own instanceof GeometryType || inherited instanceof GeometryType ? "GEOMETRY_EXTENSION" : "TYPE_EXTENSION";
                diagnostics.emitRule(decl, "domain does not specialize its base: " + relation.reason(), reason);
            }
        }
        if (inherited instanceof guru.interlis.model.OidType oid && !(own instanceof ErrorType)) {
            if (!(own instanceof guru.interlis.model.OidType derived) || oid.isNoOid()) {
                diagnostics.emitRule(decl, "OID domain does not specialize its base", "OID_EXTENSION");
            } else {
                var relation = guru.interlis.model.internal.TypeCompatibility.oidExtension(derived, oid, decl.language(),
                        this::effectiveDescriptor, units::extensionUnit);
                if (relation.decision() == guru.interlis.model.RelationDecision.DISALLOWED)
                    diagnostics.emitRule(decl, "OID domain does not specialize its base: " + relation.reason(), "OID_EXTENSION");
            }
        }
    }

    private EnumerationType effectiveEnumeration(TypeId id, EnumerationTypeSyntax syntax,
            TypeDescriptor inherited, DeclInfo declaration) {
        EnumerationType base = inherited instanceof EnumerationType e ? e : null;
        if (inherited != null && (base == null || base.treeValues())) diagnostics.emitRule(declaration, "enumeration definition requires an enumeration definition as base", "ENUM_BASE");
        if (base != null && base.id().equals(id)) diagnostics.emitRule(declaration, "cyclic enumeration inheritance", "ENUM_BASE");
        if (base != null && base.circular()) diagnostics.emitRule(declaration, "circular enumeration cannot be extended", "ENUM_CIRCULAR");
        if (base != null && syntax.circular()) diagnostics.emitRule(declaration, "enumeration extension cannot introduce circular ordering", "ENUM_ORDER");
        Map<String, EnumerationValue> values = new LinkedHashMap<>();
        if (base != null) base.values().forEach(v -> values.put(v.path(), v));
        Set<String> own = new LinkedHashSet<>();
        Set<String> finals = new LinkedHashSet<>(base == null ? Set.of() : base.finalSubtrees());
        for (var value : syntax.values()) {
            work.checkpoint();
            String path = value.path();
            String parent = path.contains(".") ? path.substring(0, path.lastIndexOf('.')) : "";
            if (value.qualified() && (base == null || base.values().stream().noneMatch(v -> v.path().equals(path))))
                diagnostics.emitRule(declaration, "qualified enum name must identify an inherited element", "ENUM_PARENT");
            if (base != null && !value.qualifiers().isEmpty()) {
                var prefixes = new ArrayList<guru.interlis.model.ReferenceSegment>();
                String prefix = path;
                for (var qualifier : value.qualifiers().reversed()) {
                    prefix = prefix.substring(0, prefix.lastIndexOf('.'));
                    prefixes.addFirst(new guru.interlis.model.ReferenceSegment(qualifier.text(), qualifier.range(),
                            Optional.ofNullable(expressions.get().enumMember(base, prefix))));
                }
                var first = prefixes.getFirst().range();
                var range = new SourceRange(first.source(), first.revision(), first.startOffset(), prefixes.getLast().range().endOffset());
                references.recordEnumReference(declaration.id(), range, prefixes, prefixes.getLast().target().orElse(null));
            }
            if (!own.add(path)) {
                diagnostics.emitRule(declaration, "duplicate enumeration value " + path, "ENUM_VALUE_UNIQUE", value.range());
                continue;
            }
            if (values.containsKey(path)) {
                if (!value.hasChildren()) diagnostics.emitRule(declaration, "extended enumeration repeats inherited value " + path, "ENUM_VALUE_UNIQUE");
            } else {
                if (!parent.isEmpty() && !values.containsKey(parent)) diagnostics.emitRule(declaration, "unknown enumeration parent " + parent, "ENUM_PARENT");
                if (finals.contains(parent)) diagnostics.emitRule(declaration, "enumeration sibling list is FINAL: " + parent, "ENUM_FINAL");
                values.put(path, new EnumerationValue(path, 0, Optional.of(value.range())));
            }
        }
        finals.addAll(syntax.finalSubtrees());
        // Preserve inherited sibling order and place new descendants under their parent.
        Map<String, List<EnumerationValue>> children = new HashMap<>();
        for (var value : values.values()) {
            work.checkpoint();
            int dot = value.path().lastIndexOf('.');
            String parent = dot < 0 ? "" : value.path().substring(0, dot);
            children.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(value);
        }
        List<EnumerationValue> ordered = new ArrayList<>(values.size());
        appendEnumerationChildren("", children, ordered);
        return new EnumerationType(id, new Origin.DeclaredOrigin(syntax.range()), ordered,
                syntax.ordered() || syntax.circular() || base != null && base.ordered(), syntax.circular(), finals, Optional.ofNullable(base).map(EnumerationType::id), false);
    }

    private void appendEnumerationChildren(String parent, Map<String, List<EnumerationValue>> children,
                                           List<EnumerationValue> result) {
        for (var value : children.getOrDefault(parent, List.of())) {
            work.checkpoint();
            result.add(new EnumerationValue(value.path(), result.size(), value.range()));
            appendEnumerationChildren(value.path(), children, result);
        }
    }

    boolean mandatoryDomain(SymbolId domain) {
        Set<SymbolId> seen = new HashSet<>();
        for (SymbolId current = domain; current != null && seen.add(current); current = state.baseOf(current)) {
            work.checkpoint();
            if (index.byId(current).filter(d -> d.modifiers().contains(guru.interlis.model.Modifier.MANDATORY)).isPresent()) return true;
            if (state.symbol(current) instanceof DomainSymbol d && d.mandatory()) return true;
        }
        return false;
    }

    boolean mandatoryType(TypeId type) {
        Set<TypeId> seen = new HashSet<>();
        while (type != null && seen.add(type) && state.type(type) instanceof DomainReferenceType reference) {
            if (mandatoryDomain(reference.targetDomain())) return true;
            type = state.declaredType(reference.targetDomain());
        }
        return false;
    }

    private NumericRange inheritRange(NumericRange own, NumericRange base, NumericTypeSyntax syntax) {
        return new NumericRange(own.minimum(),own.maximum(),own.circular()||base.circular(),
                syntax.direction()==guru.interlis.model.NumericDirection.NONE?base.direction():own.direction(),
                syntax.unit().isEmpty()?base.unit():own.unit(),syntax.referenceSystem().isEmpty()?base.referenceSystem():own.referenceSystem());
    }

    boolean assignable(TypeId actual, TypeId expected) {
        if(mandatoryType(expected) && guru.interlis.model.internal.TypeCompatibility.isUndefined(effectiveDescriptor(actual)))return false;
        return assignment(effectiveDescriptor(actual), effectiveDescriptor(expected), guru.interlis.model.AssignmentContext.NORMAL)
                .decision() == guru.interlis.model.RelationDecision.ALLOWED;
    }

    guru.interlis.model.TypeRelation assignment(TypeDescriptor actual, TypeDescriptor expected,
            guru.interlis.model.AssignmentContext context) {
        return guru.interlis.model.internal.TypeCompatibility.assign(actual, expected, this::effectiveDescriptor,
                state::baseOf, domain -> effectiveDescriptor(state.declaredType(domain)), units::extensionUnit, context);
    }

    /** Resolve once so every expression and the published attribute share the same type. */
    TypeId attributeType(DeclInfo decl) {
        TypeId existing = state.declaredType(decl.id());
        if (existing != null) return existing;
        work.checkpoint();
        AttributeDeclarationSyntax syntax = (AttributeDeclarationSyntax) decl.syntax();
        TypeId type;
        if (!resolvingAttributeTypes.add(decl.id())) {
            type = nextTypeId();
            state.defineType(new ErrorType(type, decl.origin(),
                    List.of(diagnostics.emitRule(decl, "cyclic inherited attribute type", "INHERITANCE_CYCLE"))));
            return type;
        }
        try {
            decl.owner().flatMap(inheritance::objectInheritanceBase).flatMap(base->paths.findMember(base,decl.name()))
                    .filter(base->state.symbol(base) instanceof AttributeSymbol || index.byId(base).filter(d->d.kind()==SymbolKind.ATTRIBUTE).isPresent())
                    .ifPresent(base->inheritance.bindBase(decl.id(),base));
            if (syntax.type() instanceof GenericTypeSyntax inferred && "INFERRED".equals(inferred.name())) {
                SymbolId owner = decl.owner().orElseThrow();
                var result = expressions.get().inferValue(
                        expressions.get().buildExpression(syntax.derivations().getFirst(), owner), owner);
                inferredDerivations.put(decl.id(), List.of(result.id()));
                type = result.typeId();
            } else if (syntax.type() instanceof GenericTypeSyntax generic && "INHERITED".equals(generic.name())) {
                Optional<SymbolId> base = decl.owner().flatMap(inheritance::objectInheritanceBase)
                        .flatMap(owner -> paths.findMember(owner, decl.name()));
                DeclInfo inherited = base.flatMap(index::byId).orElse(null);
                if (inherited != null && inherited.kind() == SymbolKind.ATTRIBUTE) {
                    type = attributeType(inherited);
                } else if (base.map(state::symbol).orElse(null) instanceof AttributeSymbol attribute) {
                    // ALL OF members have a bound type but no separate syntax declaration.
                    type = attribute.declaredType();
                } else {
                    type = nextTypeId();
                    state.defineType(new ErrorType(type, decl.origin(), List.of(diagnostics.emitRule(decl,
                            "MANDATORY without a type requires an inherited attribute", "ATTRIBUTE_INHERITED_TYPE"))));
                }
            } else {
                TypeDescriptor inherited = decl.modifiers().contains(guru.interlis.model.Modifier.EXTENDED)
                        ? inheritedAttributeType(decl) : null;
                type = buildType(syntax.type(), decl.id(), decl.sourceId(), inherited);
            }
            state.bindDeclaredType(decl.id(), type);
            return type;
        } finally {
            resolvingAttributeTypes.remove(decl.id());
        }
    }

    private TypeDescriptor inheritedAttributeType(DeclInfo declaration) {
        SymbolId base = state.baseOf(declaration.id());
        if (base == null) return null;
        var indexed = index.byId(base).filter(d -> d.kind() == SymbolKind.ATTRIBUTE);
        if (indexed.isPresent()) return effectiveDescriptor(attributeType(indexed.orElseThrow()));
        return state.symbol(base) instanceof AttributeSymbol attribute ? effectiveDescriptor(attribute.declaredType()) : null;
    }

    /** Simple predefined domains allowed by DomainRef. No fallback for unknown names. */
    Optional<SymbolId> builtinSimpleDomain(DeclInfo context, String name) {
        if (!Set.of("INTERLIS.URI", "INTERLIS.NAME", "INTERLIS.BOOLEAN", "INTERLIS.INTERLIS_1_DATE", "INTERLIS.HALIGNMENT", "INTERLIS.VALIGNMENT").contains(name))
            return Optional.empty();
        SymbolId symbol = new SymbolId("predefined:" + context.language() + ":domain:" + name);
        if (state.hasSymbol(symbol)) return Optional.of(symbol);
        Origin origin = new Origin.PredefinedOrigin(context.language(), name);
        TypeId type = nextTypeId();
        TypeDescriptor descriptor=switch(name) {
            case "INTERLIS.URI" -> new TextType(type,origin,TextKind.URI,java.util.OptionalInt.of(1023));
            case "INTERLIS.NAME" -> new TextType(type,origin,TextKind.NAME,java.util.OptionalInt.of(255));
            case "INTERLIS.BOOLEAN" -> new guru.interlis.model.BooleanType(type,origin);
            case "INTERLIS.INTERLIS_1_DATE" -> new TextType(type,origin,TextKind.TEXT,java.util.OptionalInt.of(8));
            default -> new guru.interlis.model.AlignmentType(type,origin,name.equals("INTERLIS.HALIGNMENT")
                    ? guru.interlis.model.AlignmentKind.HORIZONTAL : guru.interlis.model.AlignmentKind.VERTICAL);
        };
        state.defineType(descriptor);
        state.bindDeclaredType(symbol, type);
        definePredefinedDomain.accept(new DomainSymbol(new SymbolHeader(symbol, SymbolKind.DOMAIN,
                DeclaredName.synthetic(name), Optional.empty(), 0, origin, Optional.empty(), context.language(),
                Documentation.empty(), MetaAttributeSet.empty(), Set.of(guru.interlis.model.Modifier.FINAL), List.of()),
                type, Optional.empty(), false));
        return Optional.of(symbol);
    }

    TypeId buildType(TypeSyntax syntax, SymbolId context, SourceId source) {
        return buildType(syntax, context, source, null);
    }

    /** Completes owned inline types from their corresponding bases, including collection elements. */
    private TypeId buildType(TypeSyntax syntax, SymbolId context, SourceId source, TypeDescriptor inherited) {
        work.checkpoint();
        Objects.requireNonNull(syntax, "syntax");
        TypeId id = nextTypeId();
        TypeDescriptor descriptor = switch (syntax) {
            case TextTypeSyntax text -> {
                if (text.maxLength().isPresent() && text.maxLength().getAsInt() == 0)
                    yield new ErrorType(id, new Origin.DeclaredOrigin(text.range()), List.of(diagnostics.emitRule(index.byId(context).orElseThrow(),
                            "declared text maximum length must be positive", "TEXT_LENGTH", text.range())));
                yield new TextType(id, new Origin.DeclaredOrigin(text.range()), text.textKind(),
                    text.maxLength().isPresent() ? text.maxLength() : switch (text.textKind()) {
                        case NAME -> java.util.OptionalInt.of(255);
                        case URI -> java.util.OptionalInt.of(1023);
                        default -> java.util.OptionalInt.empty();
                    });
            }
            case BooleanTypeSyntax bool -> new guru.interlis.model.BooleanType(id,
                    new Origin.DeclaredOrigin(bool.range()));
            case TemporalTypeSyntax syntaxTime -> {
                String name = switch (syntaxTime.temporalKind()) {
                    case DATE -> "XMLDate"; case TIMEOFDAY -> "XMLTime"; case DATETIME -> "XMLDateTime";
                };
                var domain = temporal.find(index.byId(context).orElseThrow(), "INTERLIS." + name, Set.of(SymbolKind.DOMAIN)).orElseThrow();
                yield new DomainReferenceType(id, new Origin.DeclaredOrigin(syntaxTime.range()), domain);
            }
            case OidTypeSyntax oid -> {
                Optional<TypeId> carrier = oid.valueType().map(t -> buildType(t, context, source));
                if (oid.oidKind() == guru.interlis.model.OidKind.UUID) {
                    TypeId text = nextTypeId(); state.defineType(new TextType(text, new Origin.DeclaredOrigin(oid.range()), TextKind.TEXT, java.util.OptionalInt.of(36)));
                    carrier = Optional.of(text);
                }
                yield new guru.interlis.model.OidType(id, new Origin.DeclaredOrigin(oid.range()), oid.oidKind(), carrier);
            }
            case BlackboxTypeSyntax blackbox -> new guru.interlis.model.BlackboxType(id,
                    new Origin.DeclaredOrigin(blackbox.range()), blackbox.blackboxKind());
            case AlignmentTypeSyntax alignment -> new guru.interlis.model.AlignmentType(id,
                    new Origin.DeclaredOrigin(alignment.range()), alignment.alignment());
            case EnumTreeValueSyntax enumTree -> {
                List<DiagnosticId> errors = new ArrayList<>();
                Optional<SymbolId> domain = names.bindTarget(index.byId(context).orElseThrow(), enumTree.target(),
                        Set.of(SymbolKind.DOMAIN), ReferenceUsage.TYPE_USE, errors);
                if (domain.isEmpty()) yield new ErrorType(id, new Origin.DeclaredOrigin(enumTree.range()), errors);
                index.byId(domain.orElseThrow()).ifPresent(this::domainType);
                TypeDescriptor base=effectiveDescriptor(state.declaredType(domain.orElseThrow()));
                if(!(base instanceof EnumerationType enumeration) || enumeration.treeValues())
                    yield new ErrorType(id,new Origin.DeclaredOrigin(enumTree.range()),List.of(diagnostics.emitRule(index.byId(context).orElseThrow(),"ALL OF requires an enumeration domain","ENUM_TREE_TARGET",enumTree.range())));
                yield new EnumerationType(id,new Origin.DeclaredOrigin(enumTree.range()),enumeration.values(),enumeration.ordered(),
                        enumeration.circular(),enumeration.finalSubtrees(),Optional.of(enumeration.id()),true);
            }
            case guru.interlis.syntax.EnumArgumentTypeSyntax argument ->
                new guru.interlis.model.EnumArgumentType(id,new Origin.DeclaredOrigin(argument.range()),argument.treeValues());

            case guru.interlis.syntax.StructureValueTypeSyntax structure -> structures.bind(id,structure,index.byId(context).orElseThrow());
            case GenericTypeSyntax generic -> {
                if ("INHERITED".equals(generic.name())) {
                    yield new ErrorType(id, new Origin.DeclaredOrigin(generic.range()), List.of(diagnostics.emitRule(
                            index.byId(context).orElseThrow(), "a type can only be omitted on an inherited attribute",
                            "INHERITED_TYPE_CONTEXT")));
                }
                yield new GenericType(id, new Origin.DeclaredOrigin(generic.range()), generic.name());
            }
            case guru.interlis.syntax.AttributePathTypeSyntax path -> {
                Optional<guru.interlis.model.AttributePathType.Owner> owner = Optional.empty();
                if (path.argument().isPresent()) {
                    DeclInfo declaration = index.byId(context).orElseThrow();
                    String name = path.argument().orElseThrow().text();
                    int position = -1;
                    if (declaration.syntax() instanceof FunctionDeclarationSyntax function) {
                        for (int i = 0; i < function.parameters().size(); i++)
                            if (function.parameters().get(i).name().equals(name)) { position = i; break; }
                    }
                    if (position < 0) {
                        yield new ErrorType(id, new Origin.DeclaredOrigin(path.range()), List.of(diagnostics.emitRule(declaration,
                                "ATTRIBUTE OF @ requires an argument of this function", "ATTRIBUTE_ARGUMENT")));
                    }
                    TypeDescriptor argumentType = effectiveDescriptor(functionArgumentType(declaration, position));
                    if (declaration.language() == guru.interlis.model.LanguageVersion.ILI24
                            && argumentType instanceof CollectionType collection
                            && effectiveDescriptor(collection.elementType()) instanceof StructureValueType element) {
                        argumentType = element;
                    }
                    if (!(argumentType instanceof guru.interlis.model.ObjectArgumentType || argumentType instanceof StructureValueType
                            || argumentType instanceof ClassValueType || argumentType instanceof guru.interlis.model.AttributePathType || argumentType instanceof ErrorType))
                        diagnostics.emitRule(declaration, "ATTRIBUTE OF @ argument must describe objects, classes or an attribute path", "ATTRIBUTE_ARGUMENT_TYPE");
                    owner = Optional.of(new guru.interlis.model.AttributePathType.Argument(context, position));
                }
                Optional<ExpressionBindings.ExpressionResult> ownerClass = path.ownerClass().map(expression -> expressions.get().buildExpression(expression, index.byId(context).orElseThrow().owner().orElse(context)));
                List<TypeId> restrictions = new ArrayList<>();
                Set<Integer> mandatoryRestrictions = new HashSet<>(path.mandatoryRestrictions());
                for (var restriction : path.restrictions()) {
                    TypeId restrictedType = buildType(restriction, context, source);
                    if (mandatoryType(restrictedType)) mandatoryRestrictions.add(restrictions.size());
                    restrictions.add(restrictedType);
                }
                if (ownerClass.isPresent() && !(effectiveDescriptor(ownerClass.orElseThrow().typeId()) instanceof ClassValueType))
                    diagnostics.emitRule(index.byId(context).orElseThrow(), "ATTRIBUTE OF requires a class-valued attribute path", "ATTRIBUTE_PATH_TYPE");
                yield new guru.interlis.model.AttributePathType(id, new Origin.DeclaredOrigin(path.range()),
                        ownerClass.isPresent() ? Optional.of(new guru.interlis.model.AttributePathType.ClassAttribute(ownerClass.orElseThrow().id())) : owner,
                        restrictions, mandatoryRestrictions);
            }
            case ClassValueTypeSyntax classValue -> {
                List<DiagnosticId> errors = new ArrayList<>();
                List<SymbolId> restrictions = new ArrayList<>();
                var kinds = classValue.structureValue() ? Set.of(SymbolKind.CLASS, SymbolKind.STRUCTURE)
                        : Set.of(SymbolKind.CLASS, SymbolKind.ASSOCIATION, SymbolKind.VIEW);
                for (var name : classValue.restrictions()) {
                    names.bindTarget(index.byId(context).orElseThrow(), name, kinds, ReferenceUsage.TYPE_USE, errors).ifPresent(target -> {
                        SymbolId current = target;
                        Set<SymbolId> visited = new HashSet<>();
                        while (current != null && visited.add(current)) { work.checkpoint(); current = inheritance.objectInheritanceBase(current).orElse(null); }
                        restrictions.add(target);
                    });
                }
                yield errors.isEmpty() ? new ClassValueType(id, new Origin.DeclaredOrigin(classValue.range()), classValue.structureValue(), restrictions)
                        : new ErrorType(id, new Origin.DeclaredOrigin(classValue.range()), errors);
            }
            case guru.interlis.syntax.ObjectArgumentTypeSyntax object ->
                    buildObjectArgumentType(id, object, context);
            case guru.interlis.syntax.MetaObjectTypeSyntax meta -> {
                var declaration = index.byId(context).orElseThrow();
                var target = meta.target().flatMap(name -> {
                    var predefined = metadata.predefined(declaration, name.text(), Set.of(SymbolKind.CLASS));
                    if (predefined.isPresent()) references.recordReference(declaration, name, predefined.get(), ReferenceUsage.TYPE_USE);
                    return predefined.isPresent() ? predefined : names.bindTarget(declaration, name, Set.of(SymbolKind.CLASS), ReferenceUsage.TYPE_USE, new ArrayList<>());
                });
                target.ifPresent(idTarget -> {
                    metadata.ensureBases(idTarget);
                    var root = metadata.predefined(declaration, "INTERLIS.METAOBJECT", Set.of(SymbolKind.CLASS)).orElseThrow();
                    if (!guru.interlis.model.internal.TypeCompatibility.specializes(idTarget, root, state::baseOf))
                        diagnostics.emitRule(declaration, "METAOBJECT OF requires a metadata class", "PARAMETER_METAOBJECT_TARGET");
                });
                yield new guru.interlis.model.MetaObjectType(id, new Origin.DeclaredOrigin(meta.range()), target);
            }
            case LineTypeSyntax line -> lineForms.buildType(id, line, inherited, index.byId(context).orElseThrow());
            case FormattedTypeSyntax formatted -> formats.buildFormattedType(id, formatted, context);
            case guru.interlis.syntax.NumericTypeSyntax numeric -> {
                var invalid = new ArrayList<>(units.numericErrors(numeric, index.byId(context).orElseThrow()));
                if (!invalid.isEmpty()) yield new ErrorType(id, new Origin.DeclaredOrigin(numeric.range()), invalid);
                var range=metadata.numeric(numeric,index.byId(context).orElseThrow(),invalid);
                if (inherited instanceof NumericType parent) range = inheritRange(range, parent.range(), numeric);
                units.validateNumericUnit(range,index.byId(context).orElseThrow(),numeric.range(),invalid);
                yield invalid.isEmpty()?new NumericType(id,new Origin.DeclaredOrigin(numeric.range()),range)
                        :new ErrorType(id,new Origin.DeclaredOrigin(numeric.range()),invalid);
            }
            case EnumerationTypeSyntax enumeration -> {
                DeclInfo declaration = index.byId(context).orElseThrow();
                // Domains are merged after their base reference has been bound.
                yield declaration.kind() == SymbolKind.DOMAIN
                        ? new EnumerationType(id, new Origin.DeclaredOrigin(enumeration.range()), List.of(),
                                enumeration.ordered(), enumeration.circular(), enumeration.finalSubtrees(), Optional.empty(), false)
                        : effectiveEnumeration(id, enumeration, inherited, declaration);
            }
            case DomainReferenceSyntax reference -> {
                var declaration=index.byId(context).orElseThrow();var errors=new ArrayList<DiagnosticId>();
                var kinds = Set.of(SymbolKind.DOMAIN, SymbolKind.STRUCTURE);
                var target = declaration.kind() == SymbolKind.ATTRIBUTE
                        ? names.bindEarlierTarget(declaration, reference.name(), kinds, ReferenceUsage.TYPE_USE, errors)
                        : names.bindTarget(declaration, reference.name(), kinds, ReferenceUsage.TYPE_USE, errors);
                if(target.isEmpty())yield new ErrorType(id,new Origin.DeclaredOrigin(reference.range()),errors);
                SymbolId selected=target.orElseThrow();
                var sourceDeclaration=index.byId(selected);
                SymbolKind kind=sourceDeclaration.map(DeclInfo::kind).orElseGet(()->state.symbol(selected).kind());
                if(kind==SymbolKind.STRUCTURE)yield new StructureValueType(id,new Origin.DeclaredOrigin(reference.range()),Optional.of(selected),List.of());
                sourceDeclaration.ifPresent(this::domainType);
                yield new DomainReferenceType(id,new Origin.DeclaredOrigin(reference.range()),selected);
            }
            case ReferenceTypeSyntax reference -> {
                DeclInfo declaration = index.byId(context).orElseThrow();
                Optional<SymbolId> target = reference.target().text().equals("ANYCLASS") ? Optional.empty()
                        : Optional.of(declarations.get().bindObjectTarget(declaration, reference.target(), ReferenceUsage.TYPE_USE));
                List<SymbolId> restrictions = reference.restrictions().stream()
                        .map(name -> declarations.get().bindObjectTarget(declaration, name, ReferenceUsage.TYPE_USE)).toList();
                for (SymbolId restriction : restrictions) {
                    work.checkpoint();
                    if (target.isPresent() && !inheritance.targetSpecializes(restriction, target.orElseThrow()))
                        diagnostics.emitRule(declaration, "reference restriction must specialize its primary target", "REFERENCE_TARGET_RESTRICTION");
                }
                yield new ReferenceType(id, new Origin.DeclaredOrigin(reference.range()), target, restrictions, reference.external());
            }
            case CollectionTypeSyntax collection -> {
                var baseElement = inherited instanceof CollectionType parent ? effectiveDescriptor(parent.elementType()) : null;
                TypeId element = buildType(collection.elementType(), context, source, baseElement);
                var bounds = collection.cardinality();
                if (!collection.explicitCardinality()) {
                    var declaration = index.byId(context).orElseThrow();
                    if (declaration.syntax() instanceof AttributeDeclarationSyntax attribute
                            && attribute.type() == collection
                            && declaration.modifiers().contains(guru.interlis.model.Modifier.EXTENDED)
                            && inheritedAttributeType(declaration) instanceof CollectionType base) {
                        bounds = base.cardinality();
                    }
                }
                yield new CollectionType(id, new Origin.DeclaredOrigin(collection.range()),
                        collection.collectionKind(), bounds, element);
            }
            case CoordinateTypeSyntax coordinate -> {
                var declaration = index.byId(context).orElseThrow();
                var parent = inherited instanceof CoordinateType base ? base : null;
                List<DiagnosticId> invalid = new ArrayList<>();
                for (var axis : coordinate.axes()) invalid.addAll(units.numericErrors(axis, declaration));
                if (!invalid.isEmpty()) yield new ErrorType(id, new Origin.DeclaredOrigin(coordinate.range()), invalid);
                var axes = new ArrayList<NumericRange>();
                for (var axis : coordinate.axes()) {
                    var range = metadata.numeric(axis, declaration, invalid);
                    if (parent != null && axes.size() < parent.dimensions())
                        range = inheritRange(range, parent.axes().get(axes.size()), axis);
                    units.validateCoordinateUnit(range, declaration, axis.range(), invalid);
                    axes.add(range);
                }
                var origin = new Origin.DeclaredOrigin(coordinate.range());
                yield invalid.isEmpty() ? new CoordinateType(id, origin, coordinate.dimensions(), axes, coordinate.multiCoordinate(),
                        parent == null ? coordinate.referenceSystem() : coordinate.referenceSystem().or(parent::referenceSystem),
                        parent == null ? coordinate.rotation() : coordinate.rotation().or(parent::rotation))
                        : new ErrorType(id, origin, invalid);
            }
            case guru.interlis.syntax.ErrorSyntax error -> new ErrorType(id,
                    new Origin.DeclaredOrigin(error.range()), List.of(error.diagnosticId()));
            case guru.interlis.syntax.UnsupportedTypeSyntax unsupported -> {
                if (unsupported.featureId().equals("MISSING_FUNCTION_RETURN_TYPE")) {
                    DiagnosticId cause = null;
                    int distance = Integer.MAX_VALUE;
                    for (var diagnostic : diagnostics.syntaxErrors()) {
                        work.checkpoint();
                        var range = diagnostic.primaryRange().orElse(null);
                        if (range == null || !range.source().equals(unsupported.range().source())
                                || !range.revision().equals(unsupported.range().revision())) continue;
                        int candidate = Math.abs(range.startOffset() - unsupported.range().endOffset());
                        if (candidate < distance) { cause = diagnostic.id(); distance = candidate; }
                    }
                    if (cause == null) cause = diagnostics.emitRule(index.byId(context).orElseThrow(), "attribute type is missing", "SOURCE_MISSING_TYPE", unsupported.range());
                    yield new ErrorType(id, new Origin.DeclaredOrigin(unsupported.range()), List.of(cause));
                }
                DiagnosticId diagnostic = diagnostics.emitUnsupported(source, unsupported.range(),
                        unsupported.featureId(), unsupported.construct());
                yield new ErrorType(id, new Origin.DeclaredOrigin(unsupported.range()),
                        List.of(diagnostic));
            }
        };
        state.defineType(descriptor);
        return id;
    }

    private TypeDescriptor buildObjectArgumentType(TypeId id,
            guru.interlis.syntax.ObjectArgumentTypeSyntax syntax, SymbolId context) {
        DeclInfo owner = index.byId(context).orElseThrow();
        List<DiagnosticId> errors = new ArrayList<>();
        List<SymbolId> restrictions = new ArrayList<>();
        Optional<SymbolId> base = syntax.base().flatMap(name ->
                declarations.get().bindObjectTarget(owner, name, errors));
        for (var name : syntax.restrictions()) {
            work.checkpoint();
            Optional<SymbolId> restriction = declarations.get().bindObjectTarget(owner, name, errors);
            restriction.ifPresent(restrictions::add);
            if (base.isPresent() && restriction.isPresent()
                    && !guru.interlis.model.internal.TypeCompatibility.specializes(
                            restriction.get(), base.get(), state::baseOf)) {
                errors.add(diagnostics.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SEM-0005"),
                                Severity.ERROR, Phase.TYPE_CHECKING, "diagnostic.semantics.type")
                        .at(name.range())
                        .argument(new DiagnosticArgument.TypeNameArgument("actual", name.text()))
                        .argument(new DiagnosticArgument.TypeNameArgument("expected",
                                "specialization of " + syntax.base().orElseThrow().text()))));
            }
        }
        Origin origin = new Origin.DeclaredOrigin(syntax.range());
        return errors.isEmpty()
                ? new guru.interlis.model.ObjectArgumentType(id, origin, base, restrictions, syntax.objects())
                : new ErrorType(id, origin, errors);
    }

    TypeId errorType(SourceId source, SourceRange range, String feature) {
        TypeId id = nextTypeId();
        DiagnosticId diagnostic = diagnostics.emitUnsupported(source, range, feature, feature);
        state.defineType(new ErrorType(id, new Origin.SyntheticOrigin(
                guru.interlis.model.SyntheticReason.MISSING_TYPE, Optional.of(range)),
                List.of(diagnostic)));
        return id;
    }

    TypeId builtinBoolean(guru.interlis.model.LanguageVersion language) {
        return booleanTypes.computeIfAbsent(language,version->{
            TypeId id=nextTypeId();state.defineType(new guru.interlis.model.BooleanType(id,new Origin.PredefinedOrigin(version,"BOOLEAN")));return id;
        });
    }

    TypeId nextTypeId() {
        return state.nextTypeId();
    }

    boolean isBoolean(TypeId typeId) {
        var type=effectiveDescriptor(typeId);
        return type instanceof guru.interlis.model.BooleanType || guru.interlis.model.internal.TypeCompatibility.isUndefined(type);
    }

    boolean isNumeric(TypeId typeId) {
        var type=effectiveDescriptor(typeId);
        return type instanceof NumericType || guru.interlis.model.internal.TypeCompatibility.isUndefined(type);
    }

    TypeDescriptor effectiveDescriptor(TypeId typeId) {
        TypeDescriptor descriptor = state.type(typeId);
        Set<TypeId> seen = new HashSet<>();
        while (descriptor instanceof DomainReferenceType reference && seen.add(descriptor.id())) {
            work.checkpoint();
            TypeId target = state.declaredType(reference.targetDomain());
            if (target == null) break;
            descriptor = state.type(target);
        }
        return descriptor;
    }

    String typeName(TypeId id) {
        TypeDescriptor descriptor = effectiveDescriptor(id);
        if(descriptor instanceof guru.interlis.model.EnumArgumentType argument)return argument.treeValues()?"ENUMTREEVAL":"ENUMVAL";
        if (descriptor instanceof TextType text) {
            return text.textKind().name() + (text.maxLength().isPresent() ? "*" + text.maxLength().getAsInt() : "");
        }
        return descriptor == null ? "UNKNOWN" : descriptor.kind().name();
    }

    String assignmentTypeName(TypeId id) {
        if (!(effectiveDescriptor(id) instanceof NumericType numeric)) return typeName(id);
        var range = numeric.range();
        String bounds = range.minimum().isEmpty() && range.maximum().isEmpty() ? "NUMERIC"
                : range.minimum().map(DecimalLiteral::lexeme).orElse("*") + ".."
                + range.maximum().map(DecimalLiteral::lexeme).orElse("*");
        return bounds + range.unit().map(units::extensionUnit).map(unit -> " [" + unit.name().value() + "]").orElse("");
    }

    void buildEffectiveTypes() {
        for (Map.Entry<SymbolId, TypeId> entry : state.declaredTypesInBuildOrder()) {
            work.checkpoint();
            var effective = effectiveType(entry.getValue());
            state.setEffectiveType(entry.getKey(), effective);
            if ((!effective.aliasPath().isEmpty() || state.type(effective.effectiveType()) instanceof CollectionType)
                    && state.symbol(entry.getKey()) instanceof AttributeSymbol attribute
                    && !attribute.header().has(Modifier.ABSTRACT)) {
                index.byId(attribute.id()).ifPresent(declaration -> validateAbstractDomainUse(declaration, effective));
            }
        }
    }

    private void validateAbstractDomainUse(DeclInfo declaration, EffectiveType type) {
        Set<TypeId> collections = null;
        while (true) {
            for (SymbolId alias : type.aliasPath()) {
                work.checkpoint();
                if (state.symbol(alias) instanceof DomainSymbol domain
                        && domain.header().has(Modifier.ABSTRACT)
                        && domain.origin() instanceof Origin.DeclaredOrigin) {
                    diagnostics.emitRule(declaration, "an attribute using an abstract domain must be abstract",
                            "ATTRIBUTE_ABSTRACT_DOMAIN");
                    return;
                }
            }
            if (!(state.type(type.effectiveType()) instanceof CollectionType collection)) return;
            if (collections == null) collections = new HashSet<>();
            if (!collections.add(collection.id())) return;
            type = effectiveType(collection.elementType());
        }
    }

    private EffectiveType effectiveType(TypeId declared) {
        List<SymbolId> aliasPath = new ArrayList<>();
        TypeId current = declared;
        Set<TypeId> seen = new HashSet<>();
        while (true) {
            work.checkpoint();
            TypeDescriptor descriptor = state.type(current);
            if (!(descriptor instanceof DomainReferenceType reference)) {
                break;
            }
            if (!seen.add(current)) {
                break;
            }
            aliasPath.add(reference.targetDomain());
            Symbol symbol = state.symbol(reference.targetDomain());
            if (symbol instanceof DomainSymbol domain) {
                current = domain.typeId();
            } else {
                break;
            }
        }
        return new EffectiveType(declared, current, aliasPath);
    }

    List<ExpressionId> inferredDerivations(SymbolId declaration) {
        return inferredDerivations.get(declaration);
    }

    void defineType(TypeDescriptor type) { state.defineType(type); }

    void replaceType(TypeDescriptor type) { state.replaceType(type); }

    void bindDeclaredType(SymbolId symbol, TypeId type) { state.bindDeclaredType(symbol, type); }

    int nextTypeSequence() { return state.nextTypeSequence(); }
}
