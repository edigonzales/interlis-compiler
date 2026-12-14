package guru.interlis.compiler.internal;

import guru.interlis.compiler.AnalysisSnapshot;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.DerivationKind;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.Modifier;
import guru.interlis.model.Origin;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRange;
import guru.interlis.syntax.AssociationDeclarationSyntax;
import guru.interlis.syntax.AttributeDeclarationSyntax;
import guru.interlis.syntax.ClassDeclarationSyntax;
import guru.interlis.syntax.ConstraintDeclarationSyntax;
import guru.interlis.syntax.DeclarationSyntax;
import guru.interlis.syntax.DomainDeclarationSyntax;
import guru.interlis.syntax.ExternalConstraintSyntax;
import guru.interlis.syntax.FunctionDeclarationSyntax;
import guru.interlis.syntax.EnumerationTypeSyntax;
import guru.interlis.syntax.ModelSyntax;
import guru.interlis.syntax.RecoveredSyntax;
import guru.interlis.syntax.RoleDeclarationSyntax;
import guru.interlis.syntax.StructureDeclarationSyntax;
import guru.interlis.syntax.SyntaxNode;
import guru.interlis.syntax.SyntaxSnapshot;
import guru.interlis.syntax.TokenKind;
import guru.interlis.syntax.TopicSyntax;
import guru.interlis.syntax.UnitDeclarationSyntax;
import guru.interlis.syntax.ViewDeclarationSyntax;
import guru.interlis.syntax.TypeSyntax;
import guru.interlis.syntax.UnsupportedDeclarationSyntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Indexes syntax declarations and reuses only unambiguous stable anchors. */
final class DeclarationIndexer {
    private int counter;
    private int declarationOrder;
    private java.util.NavigableMap<Integer,guru.interlis.syntax.SourceMetadata> currentMetadata=new java.util.TreeMap<>();
    private List<guru.interlis.syntax.SyntaxToken> currentTokens = List.of();
    private record Anchor(SourceId source, SymbolKind kind, String name) { }
    private final Map<Anchor, SymbolId> previous = new HashMap<>();
    private String allocationPrefix;
    private final Set<SymbolId> reservedPrevious = new HashSet<>();
    private final Set<SymbolId> assigned = new HashSet<>();
    private final Map<SymbolId, DeclInfo> byId = new LinkedHashMap<>();
    private final Map<SymbolId, List<DeclInfo>> children = new LinkedHashMap<>();
    private final Map<String, List<DeclInfo>> byQualifiedName = new LinkedHashMap<>();
    private final Map<SymbolId, SymbolId> modelOf = new LinkedHashMap<>();
    private final List<ModelDecl> modelEntries = new ArrayList<>();

    IndexedDeclarations index(List<SyntaxSnapshot> snapshots, Optional<AnalysisSnapshot> previousAnalysis,
                              CancellationToken cancellation) {
        previousAnalysis.ifPresent(analysis -> preparePrevious(analysis, cancellation));
        List<SyntaxSnapshot> sorted = new ArrayList<>(snapshots);
        sorted.sort(Comparator.comparing(s -> s.source().id().value()));
        for (SyntaxSnapshot snapshot : sorted) {
            String identity=snapshot.source().id().value();
            allocationPrefix="sym-"+guru.interlis.source.Hex.encode(guru.interlis.source.Sha256.digestUtf16(
                    identity.length()+":"+identity+":"+snapshot.source().revision().value()+":"+snapshot.source().contentFingerprint().value()))+"-";
            currentTokens = snapshot.tokens();
            currentMetadata.clear();snapshot.metadata().forEach((range,value)->currentMetadata.put(range.startOffset(),value));
            for (ModelSyntax model : snapshot.root().models()) {
                SourceId sourceId = snapshot.source().id();
                String name = model.name();
                DeclInfo declaration = create(SymbolKind.MODEL, name, Optional.empty(),
                        model.range(), declarationNameRange(model, model.name()), model.languageVersion(),
                        Set.of(), model, sourceId, name, Optional.empty(), 0);
                modelEntries.add(new ModelDecl(declaration, snapshot.source()));
                register(snapshot.source().id(), declaration, null);
                walkModel(model, declaration, snapshot.source().id());
            }
        }
        return previous.isEmpty() ? freeze() : reuseUnambiguous();
    }

    private IndexedDeclarations freeze() {
        return new IndexedDeclarations(modelEntries, byId, children, byQualifiedName, modelOf);
    }

    private void walkEnumeration(DeclInfo declaration, TypeSyntax type, String pathPrefix) {
        while (type instanceof guru.interlis.syntax.CollectionTypeSyntax collection) type = collection.elementType();
        if (type instanceof EnumerationTypeSyntax enumeration) {
            for (var value : enumeration.values()) {
                String name = pathPrefix + value.path();
                var element = create(SymbolKind.ENUM_ELEMENT, name, Optional.of(declaration.id()),
                        value.range(), Optional.of(value.range()), declaration.language(), Set.of(), enumeration,
                        declaration.sourceId(), declaration.qualifiedName() + "." + name, Optional.empty(), 0);
                register(declaration.sourceId(), element, declaration.id());
            }
        }
    }

    private Optional<SourceRange> declarationNameRange(SyntaxNode node, String name) {
        var range = node.range();
        int low = 0;
        int high = currentTokens.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (currentTokens.get(mid).range().startOffset() < range.startOffset()) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        for (int i = low; i < currentTokens.size(); i++) {
            var token = currentTokens.get(i);
            if (token.range().startOffset() >= range.endOffset()) break;
            if (token.kind() == TokenKind.IDENTIFIER
                    && token.text().equals(name)
                    && token.range().endOffset() <= range.endOffset()) {
                return Optional.of(token.range());
            }
        }
        return Optional.empty();
    }

    private void preparePrevious(AnalysisSnapshot analysis, CancellationToken cancellation) {
        var graph = analysis.semanticGraph();
        var names = new HashMap<SymbolId, String>();
        graph.qualifiedNames().forEach((name, symbols) -> {
            String qualified = name.toString();
            for (SymbolId symbol : symbols) {
                cancellation.throwIfCancellationRequested();
                names.putIfAbsent(symbol, qualified);
            }
        });

        var anchors = new HashMap<SymbolId, Anchor>();
        var counts = new HashMap<Anchor, Integer>();
        for (var symbol : graph.symbols()) {
            cancellation.throwIfCancellationRequested();
            if (!(symbol.origin() instanceof Origin.DeclaredOrigin declared)) {
                continue;
            }
            String name = names.getOrDefault(symbol.id(), symbol.name().value());
            if (symbol.kind() == SymbolKind.CONSTRAINT) {
                var ownerName = symbol.owner().map(names::get);
                if (ownerName.isPresent()) {
                    name = ownerName.orElseThrow() + "#" + symbol.name().value();
                }
            }
            var anchor = new Anchor(declared.range().source(), symbol.kind(), name);
            anchors.put(symbol.id(), anchor);
            counts.merge(anchor, 1, Integer::sum);
            reservedPrevious.add(symbol.id());
        }
        for (var symbol : graph.symbols()) {
            cancellation.throwIfCancellationRequested();
            if (!anchors.containsKey(symbol.id())) {
                continue;
            }
            var current = symbol;
            while (counts.getOrDefault(anchors.get(current.id()), 0) == 1) {
                cancellation.throwIfCancellationRequested();
                if (current.owner().isEmpty()) {
                    previous.put(anchors.get(symbol.id()), symbol.id());
                    break;
                }
                current = graph.symbol(current.owner().orElseThrow()).orElseThrow();
            }
        }
    }

    /** Delay reuse until all current declarations and their owners are known.
     * Duplicate ordinals are never evidence of continuity. New allocations include
     * exact source identity/revision/content, so deletion/recreation cannot recycle
     * an old id merely because a per-run counter happened to return to that value. */
    private IndexedDeclarations reuseUnambiguous() {
        var counts=new HashMap<Anchor,Integer>();
        for(var declaration:byId.values())counts.merge(anchor(declaration),1,Integer::sum);
        var identities=new HashMap<SymbolId,SymbolId>();
        boolean remapped = false;
        for(var declaration:byId.values()) {
            var current=declaration;boolean unique=true;
            while(true) {
                if(counts.get(anchor(current))!=1){unique=false;break;}
                if(current.owner().isEmpty())break;
                current=byId.get(current.owner().orElseThrow());
            }
            var previousId = unique ? previous.get(anchor(declaration)) : null;
            identities.put(declaration.id(), previousId == null ? declaration.id() : previousId);
            // Every previous ID was reserved before allocating the current IDs.
            remapped |= previousId != null;
        }
        if (!remapped) {
            return freeze();
        }
        var declarations=new LinkedHashMap<SymbolId,DeclInfo>();
        for(var d:byId.values())declarations.put(d.id(),new DeclInfo(identities.get(d.id()),d.kind(),d.name(),
                d.owner().map(identities::get),d.order(),d.origin(),d.nameRange(),d.language(),d.modifiers(),d.syntax(),
                d.sourceId(),d.qualifiedName(),d.featureId(),d.metadata()));
        var newChildren=new LinkedHashMap<SymbolId,List<DeclInfo>>();
        children.forEach((owner,list)->newChildren.put(identities.get(owner),list.stream().map(d->declarations.get(d.id())).toList()));
        var newNames=new LinkedHashMap<String,List<DeclInfo>>();
        byQualifiedName.forEach((name,list)->newNames.put(name,list.stream().map(d->declarations.get(d.id())).toList()));
        var newModels=new LinkedHashMap<SymbolId,SymbolId>();
        modelOf.forEach((id,model)->newModels.put(identities.get(id),identities.get(model)));
        var newById=new LinkedHashMap<SymbolId,DeclInfo>();declarations.values().forEach(d->newById.put(d.id(),d));
        return new IndexedDeclarations(modelEntries.stream()
                .map(model -> new ModelDecl(declarations.get(model.id()), model.source())).toList(),
                newById,newChildren,newNames,newModels);
    }
    private Anchor anchor(DeclInfo declaration) { return new Anchor(declaration.sourceId(),declaration.kind(),declaration.qualifiedName()); }

    private void walkModel(ModelSyntax model, DeclInfo modelDecl, SourceId sourceId) {
        for (SyntaxNode member : model.members()) {
            walkMember(member, modelDecl, sourceId, model.languageVersion());
        }
    }

    private void walkMember(SyntaxNode node, DeclInfo owner, SourceId sourceId,
                            LanguageVersion language) {
        if (node instanceof RecoveredSyntax recovered) {
            for (SyntaxNode child : recovered.children()) {
                walkMember(child, owner, sourceId, language);
            }
            return;
        }
        if (node instanceof TopicSyntax topic) {
            DeclInfo declaration = create(SymbolKind.TOPIC, topic.name(), Optional.of(owner.id()),
                    topic.range(), declarationNameRange(topic, topic.name()), language, topic.modifiers(), topic,
                    sourceId, owner.qualifiedName() + "." + topic.name(),
                    Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            for (SyntaxNode child : topic.members()) {
                walkMember(child, declaration, sourceId, language);
            }
            return;
        }
        if (node instanceof ClassDeclarationSyntax clazz) {
            DeclInfo declaration = create(SymbolKind.CLASS, clazz.name(), Optional.of(owner.id()),
                    clazz.range(), clazz.nameRange(), language, clazz.modifiers(), clazz,
                    sourceId, owner.qualifiedName() + "." + clazz.name(),
                    Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            for (SyntaxNode child : clazz.members()) {
                walkMember(child, declaration, sourceId, language);
            }
            return;
        }
        if (node instanceof StructureDeclarationSyntax structure) {
            DeclInfo declaration = create(SymbolKind.STRUCTURE, structure.name(),
                    Optional.of(owner.id()), structure.range(), structure.nameRange(), language,
                    structure.modifiers(), structure, sourceId,
                    owner.qualifiedName() + "." + structure.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            for (SyntaxNode child : structure.members()) {
                walkMember(child, declaration, sourceId, language);
            }
            return;
        }
        if (node instanceof AssociationDeclarationSyntax association) {
            DeclInfo declaration = create(SymbolKind.ASSOCIATION, association.name(),
                    Optional.of(owner.id()), association.range(), association.nameRange(), language,
                    association.modifiers(), association, sourceId,
                    owner.qualifiedName() + "." + association.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            association.derivedFrom().ifPresent(base -> {
                DeclInfo alias = create(SymbolKind.VIEW_BASE, base.alias().text(), Optional.of(declaration.id()),
                        base.alias().range(), base.renamed() ? Optional.of(base.alias().range()) : Optional.empty(), language, Set.of(), base.target(), sourceId,
                        declaration.qualifiedName() + "." + base.alias().text(), Optional.empty(), 0);
                register(sourceId, alias, declaration.id());
            });
            for (RoleDeclarationSyntax role : association.roles()) {
                walkMember(role, declaration, sourceId, language);
            }
            for (AttributeDeclarationSyntax attribute : association.attributes()) {
                walkMember(attribute, declaration, sourceId, language);
            }
            for (ConstraintDeclarationSyntax constraint : association.constraints()) {
                walkMember(constraint, declaration, sourceId, language);
            }
            return;
        }
        if (node instanceof guru.interlis.syntax.GraphicDeclarationSyntax graphic) {
            var declaration=create(SymbolKind.GRAPHIC,graphic.name(),Optional.of(owner.id()),graphic.range(),graphic.nameRange(),language,graphic.modifiers(),graphic,sourceId,owner.qualifiedName()+"."+graphic.name(),Optional.empty(),0);
            register(sourceId,declaration,owner.id());
            for(var rule:graphic.rules()) walkMember(rule,declaration,sourceId,language);
            return;
        }
        if (node instanceof guru.interlis.syntax.GraphicDeclarationSyntax.Rule rule) {
            var declaration=create(SymbolKind.DRAWING_RULE,rule.name(),Optional.of(owner.id()),rule.range(),rule.nameRange(),language,rule.modifiers(),rule,sourceId,owner.qualifiedName()+"."+rule.name(),Optional.empty(),0);
            register(sourceId,declaration,owner.id()); return;
        }
        if (node instanceof ViewDeclarationSyntax view) {
            DeclInfo declaration = create(SymbolKind.VIEW, view.name(), Optional.of(owner.id()),
                    view.range(), view.nameRange(), language, view.modifiers(), view, sourceId,
                    owner.qualifiedName() + "." + view.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            List<ViewDeclarationSyntax.Base> bases = new ArrayList<>();
            view.formation().ifPresent(f -> bases.addAll(f.bases()));
            view.baseExtensions().forEach(e -> bases.addAll(e.extensions()));
            for (var base : bases) {
                DeclInfo alias = create(SymbolKind.VIEW_BASE, base.alias().text(), Optional.of(declaration.id()),
                        base.alias().range(), base.renamed() ? Optional.of(base.alias().range()) : Optional.empty(), language, Set.of(), base.target(), sourceId,
                        declaration.qualifiedName() + "." + base.alias().text(), Optional.empty(), 0);
                register(sourceId, alias, declaration.id());
            }
            for (var member : view.members()) if (member instanceof ViewDeclarationSyntax.Attribute attribute)
                walkMember(attribute.declaration(), declaration, sourceId, language);
            for (var constraint : view.constraints()) walkMember(constraint, declaration, sourceId, language);
            return;
        }
        if (node instanceof guru.interlis.syntax.MetadataBasketDeclarationSyntax basket) {
            DeclInfo declaration = create(SymbolKind.METADATA_BASKET, basket.name(), Optional.of(owner.id()),
                    basket.range(), basket.nameRange(), language, basket.modifiers(), basket, sourceId,
                    owner.qualifiedName() + "." + basket.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            for (var object : basket.objects()) walkMember(object, declaration, sourceId, language);
            return;
        }
        if (node instanceof guru.interlis.syntax.MetadataBasketDeclarationSyntax.ObjectDeclaration object) {
            DeclInfo declaration = create(SymbolKind.METAOBJECT, object.name(), Optional.of(owner.id()),
                    object.range(), Optional.of(object.range()), language, Set.of(), object, sourceId,
                    owner.qualifiedName() + "." + object.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id()); return;
        }
        if (node instanceof guru.interlis.syntax.ContextDeclarationSyntax context) {
            DeclInfo declaration = create(SymbolKind.CONTEXT, context.name(), Optional.of(owner.id()),
                    context.range(), context.nameRange(), language, Set.of(), context, sourceId,
                    owner.qualifiedName() + "." + context.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id()); return;
        }
        if (node instanceof guru.interlis.syntax.ParameterDeclarationSyntax parameter) {
            DeclInfo declaration = create(SymbolKind.PARAMETER, parameter.name(), Optional.of(owner.id()),
                    parameter.range(), parameter.nameRange(), language, parameter.modifiers(), parameter, sourceId,
                    owner.qualifiedName() + "." + parameter.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            walkEnumeration(declaration, parameter.type(), "");
            return;
        }
        if (node instanceof FunctionDeclarationSyntax function) {
            DeclInfo declaration = create(SymbolKind.FUNCTION, function.name(),
                    Optional.of(owner.id()), function.range(), function.nameRange(), language,
                    Set.of(), function, sourceId,
                    owner.qualifiedName() + "." + function.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            for (var argument : function.parameters()) {
                walkEnumeration(declaration, argument.type(), argument.name() + ".");
            }
            walkEnumeration(declaration, function.returnType(), "<result>.");
            return;
        }
        if (node instanceof guru.interlis.syntax.LineFormDeclarationSyntax form) {
            DeclInfo declaration = create(SymbolKind.LINE_FORM, form.name(), Optional.of(owner.id()),
                    form.range(), form.nameRange(), language, Set.of(), form, sourceId,
                    owner.qualifiedName() + "." + form.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id()); return;
        }
        if (node instanceof UnitDeclarationSyntax unit) {
            DeclInfo declaration = create(SymbolKind.UNIT, unit.name(), Optional.of(owner.id()),
                    unit.range(), unit.nameRange(), language,
                    unit.abstractUnit() ? Set.of(Modifier.ABSTRACT) : Set.of(), unit,
                    sourceId, owner.qualifiedName() + "." + unit.name(),
                    Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            return;
        }
        if (node instanceof DomainDeclarationSyntax domain) {
            DeclInfo declaration = create(SymbolKind.DOMAIN, domain.name(), Optional.of(owner.id()),
                    domain.range(), domain.nameRange(), language, domain.modifiers(), domain,
                    sourceId, owner.qualifiedName() + "." + domain.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            walkEnumeration(declaration, domain.type(), "");
            for (ConstraintDeclarationSyntax constraint : domain.constraints()) {
                walkMember(constraint, declaration, sourceId, language);
            }
            return;
        }
        if (node instanceof AttributeDeclarationSyntax attribute) {
            DeclInfo declaration = create(SymbolKind.ATTRIBUTE, attribute.name(),
                    Optional.of(owner.id()), attribute.range(), attribute.nameRange(), language,
                    attribute.modifiers(), attribute, sourceId,
                    owner.qualifiedName() + "." + attribute.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            walkEnumeration(declaration, attribute.type(), "");
            return;
        }
        if (node instanceof RoleDeclarationSyntax role) {
            DeclInfo declaration = create(SymbolKind.ROLE, role.name(), Optional.of(owner.id()),
                    role.range(), role.nameRange(), language, role.modifiers(), role, sourceId,
                    owner.qualifiedName() + "." + role.name(), Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            return;
        }
        if (node instanceof ExternalConstraintSyntax external) {
            String name = external.constraint().name().orElse(
                    "constraint@" + external.range().startOffset());
            DeclInfo declaration = create(SymbolKind.CONSTRAINT, name, Optional.of(owner.id()),
                    external.range(), external.constraint().name().flatMap(n->declarationNameRange(external.constraint(),n)), language, Set.of(), external, sourceId,
                    owner.qualifiedName() + "#" + name, Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            return;
        }
        if (node instanceof ConstraintDeclarationSyntax constraint) {
            String name = constraint.name().orElse("constraint@" + constraint.range().startOffset());
            DeclInfo declaration = create(SymbolKind.CONSTRAINT, name, Optional.of(owner.id()),
                    constraint.range(), constraint.name().flatMap(n->declarationNameRange(constraint,n)), language, Set.of(), constraint, sourceId,
                    owner.qualifiedName() + "#" + name, Optional.empty(), 0);
            register(sourceId, declaration, owner.id());
            return;
        }
        if (node instanceof UnsupportedDeclarationSyntax unsupported) {
            String name = "unsupported@" + unsupported.range().startOffset();
            DeclInfo declaration = create(SymbolKind.UNSUPPORTED, name, Optional.of(owner.id()),
                    unsupported.range(), Optional.empty(), language, Set.of(), unsupported, sourceId,
                    owner.qualifiedName() + "#" + name, Optional.of(unsupported.featureId()), 0);
            register(sourceId, declaration, owner.id());
            return;
        }
        // Unknown node: keep it visible as unsupported declaration.
        String name = "unsupported@" + node.range().startOffset();
        DeclInfo declaration = create(SymbolKind.UNSUPPORTED, name, Optional.of(owner.id()),
                node.range(), Optional.empty(), language, Set.of(), node, sourceId,
                owner.qualifiedName() + "#" + name, Optional.of("UNKNOWN_SYNTAX"), 0);
        register(sourceId, declaration, owner.id());
    }

    private DeclInfo create(SymbolKind kind, String name, Optional<SymbolId> owner,
                            SourceRange range, Optional<SourceRange> nameRange,
                            LanguageVersion language, Set<Modifier> modifiers, SyntaxNode syntax,
                            SourceId sourceId, String qualifiedName,
                            Optional<String> featureId, int localOrdinal) {
        SymbolId id;
        do { id=new SymbolId(allocationPrefix+(++counter)); }
        while(reservedPrevious.contains(id)||assigned.contains(id));
        assigned.add(id);
        // Source order must not depend on whether an identity was reused or allocated.
        return new DeclInfo(id, kind, name, owner, ++declarationOrder, new Origin.DeclaredOrigin(range),
                nameRange, language, modifiers, syntax, sourceId, qualifiedName, featureId,sourceMetadata(range,nameRange));
    }

    private guru.interlis.syntax.SourceMetadata sourceMetadata(SourceRange range,Optional<SourceRange> name) {
        var attributes=new ArrayList<guru.interlis.syntax.SourceMetadata.Attribute>();var documentation=new ArrayList<guru.interlis.syntax.SourceMetadata.Text>();
        int end=name.map(SourceRange::startOffset).orElse(range.startOffset());
        if(end<range.startOffset())end=range.startOffset();
        for(var metadata:currentMetadata.subMap(range.startOffset(),true,end,true).values()) {
            attributes.addAll(metadata.attributes());documentation.addAll(metadata.documentation());
        }
        return new guru.interlis.syntax.SourceMetadata(attributes,documentation);
    }

    private void register(SourceId sourceId, DeclInfo declaration, SymbolId owner) {
        byId.put(declaration.id(), declaration);
        children.computeIfAbsent(declaration.id(), ignored -> new ArrayList<>());
        if (owner != null) {
            children.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(declaration);
            modelOf.put(declaration.id(), modelOf.getOrDefault(owner, owner));
        } else {
            modelOf.put(declaration.id(), declaration.id());
        }
        byQualifiedName.computeIfAbsent(declaration.qualifiedName(),
                ignored -> new ArrayList<>()).add(declaration);
    }
}
