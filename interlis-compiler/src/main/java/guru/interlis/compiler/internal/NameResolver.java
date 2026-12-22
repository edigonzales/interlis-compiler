package guru.interlis.compiler.internal;

import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.internal.DeclarationNamespaces;
import guru.interlis.source.SourceRange;
import guru.interlis.syntax.NameSyntax;
import guru.interlis.syntax.TopicSyntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Scope-aware deterministic name resolution over the declaration index. */
final class NameResolver {
    private final IndexedDeclarations index;
    private final Map<SymbolId, List<ImportTargets.Target>> importsByModel;

    NameResolver(IndexedDeclarations index, Closure closure) {
        this.index = Objects.requireNonNull(index, "index");
        Map<SymbolId, List<ImportTargets.Target>> targets = new LinkedHashMap<>();
        for (Closure.ImportEdge edge : closure.importEdges()) {
            targets.computeIfAbsent(edge.importer().id(), ignored -> new ArrayList<>())
                    .add(new ImportTargets.Target(edge.target().id(), edge.site().unqualified()));
        }
        Map<SymbolId, List<ImportTargets.Target>> frozen = new LinkedHashMap<>();
        targets.forEach((key, value) -> frozen.put(key, List.copyOf(value)));
        this.importsByModel = Map.copyOf(frozen);
    }

    Resolution resolve(SymbolId owner, NameSyntax name, Set<SymbolKind> expected) {
        return resolve(owner, name, expected, true);
    }

    Resolution resolve(SymbolId owner, NameSyntax name, Set<SymbolKind> expected, boolean relativeQualifiers) {
        return resolve(owner, name, expected, relativeQualifiers, false);
    }

    /**
     * Resolves a name at its source location. For uses that require prior declaration, only
     * declarations in the using model are subject to its source order. Imports are already
     * bound to their provider models by the closure.
     */
    Resolution resolve(SymbolId owner, NameSyntax name, Set<SymbolKind> expected,
                       boolean relativeQualifiers, boolean preceding) {
        var model = index.modelOfSymbol(owner).orElse(null);
        var imports = model == null ? List.<ImportTargets.Target>of()
                : importsByModel.getOrDefault(model, List.of());
        SourceRange cutoff = preceding ? name.range() : null;
        var segments = name.segments();
        if (segments.size() == 1) {
            String simple = segments.getFirst().text();
            for (SymbolId scope = owner; scope != null; ) {
                var declaration = index.byId(scope).orElse(null);
                if (declaration == null) break;
                if (declaration.kind() == SymbolKind.TOPIC && !expected.contains(SymbolKind.TOPIC)) {
                    // Choose the nearest type namespace before checking the required
                    // kind. A local class also hides an outer domain of the same name.
                    var kinds = DeclarationNamespaces.TYPE_KINDS.containsAll(expected)
                            ? DeclarationNamespaces.TYPE_KINDS : expected;
                    var candidates = topicMembers(scope, simple, kinds, model, cutoff);
                    if (!candidates.isEmpty()) {
                        if (candidates.size() == 1 && !expected.contains(index.byId(candidates.getFirst()).orElseThrow().kind()))
                            return new Resolution(Status.WRONG_KIND, Optional.empty(), candidates);
                        return resolution(candidates);
                    }
                } else {
                    var candidates = members(scope, simple, expected, model, cutoff);
                    if (!candidates.isEmpty()) return resolution(candidates);
                }
                scope = declaration.owner().orElse(null);
            }
            var candidates = new LinkedHashSet<SymbolId>();
            for (var target : imports) {
                if (target.unqualified()) candidates.addAll(members(target.target(), simple, expected, model, cutoff));
            }
            return resolution(candidates);
        }

        String qualifier = segments.getFirst().text();
        var ownModel = model == null ? null : index.byId(model).orElseThrow();
        var qualifiers = new LinkedHashSet<SymbolId>();
        if (ownModel != null && ownModel.name().equals(qualifier)) qualifiers.add(model);
        for (var target : imports) {
            if (index.byId(target.target()).orElseThrow().name().equals(qualifier)) qualifiers.add(target.target());
        }
        // A model qualifier identifies the owner, including when the requested member is absent.
        if (!qualifiers.isEmpty()) {
            var exact = qualifiedMembers(name.text(), expected, qualifiers, model, cutoff);
            if (!exact.isEmpty()) return resolution(exact);
            if (segments.size() == 3) {
                return qualifiedTopicMember(qualifier + "." + segments.get(1).text(),
                        segments.getLast().text(), expected, qualifiers, model, cutoff);
            }
        } else if (relativeQualifiers && ownModel != null) {
            Set<SymbolId> local = Set.of(model);
            var exact = qualifiedMembers(ownModel.name() + "." + name.text(), expected, local, model, cutoff);
            if (!exact.isEmpty()) return resolution(exact);
            if (segments.size() == 2) {
                return qualifiedTopicMember(ownModel.name() + "." + qualifier,
                        segments.getLast().text(), expected, local, model, cutoff);
            }
        }
        return resolution(List.of());
    }

    private List<SymbolId> qualifiedMembers(String name, Set<SymbolKind> kinds, Set<SymbolId> models,
                                           SymbolId useModel, SourceRange cutoff) {
        return index.byQualifiedName(name).stream()
                .filter(d -> kinds.contains(d.kind()) && index.modelOfSymbol(d.id()).filter(models::contains).isPresent())
                .filter(d -> visibleAt(d, useModel, cutoff))
                .map(DeclInfo::id).toList();
    }

    private Resolution qualifiedTopicMember(String topicName, String member, Set<SymbolKind> expected,
                                            Set<SymbolId> models, SymbolId useModel, SourceRange cutoff) {
        var topics = qualifiedMembers(topicName, Set.of(SymbolKind.TOPIC), models, useModel, cutoff);
        if (topics.size() != 1) return resolution(topics);
        return resolution(topicMembers(topics.getFirst(), member, expected, useModel, cutoff));
    }

    private List<SymbolId> members(SymbolId owner, String name, Set<SymbolKind> kinds,
                                   SymbolId useModel, SourceRange cutoff) {
        var scope = index.byId(owner).orElse(null);
        if (scope == null) return List.of();

        // Constraints and unsupported declarations use '#' instead of '.' in the index.
        var candidates = kinds.contains(SymbolKind.CONSTRAINT) || kinds.contains(SymbolKind.UNSUPPORTED)
                ? index.children(owner) : index.byQualifiedName(scope.qualifiedName() + "." + name);
        if (candidates.isEmpty()) return List.of();

        var matches = new ArrayList<SymbolId>();
        for (var candidate : candidates) {
            if (owner.equals(candidate.owner().orElse(null)) && candidate.name().equals(name)
                    && kinds.contains(candidate.kind()) && visibleAt(candidate, useModel, cutoff)) {
                matches.add(candidate.id());
            }
        }
        return matches;
    }

    private boolean visibleAt(DeclInfo declaration, SymbolId useModel, SourceRange cutoff) {
        return cutoff == null || !declaration.sourceId().equals(cutoff.source())
                || declaration.nameRange().orElseGet(() -> declaration.syntax().range()).startOffset() < cutoff.startOffset()
                || !index.modelOfSymbol(declaration.id()).orElseThrow().equals(useModel);
    }

    /** A topic's base lookup skips inherited members, since topics cannot contain topics. */
    private List<SymbolId> topicMembers(SymbolId topic, String name, Set<SymbolKind> kinds,
                                       SymbolId useModel, SourceRange cutoff) {
        Set<SymbolId> seen = new LinkedHashSet<>();
        for (SymbolId current = topic; current != null && seen.add(current); ) {
            var local = members(current, name, kinds, useModel, cutoff);
            if (!local.isEmpty()) return local;
            var declaration = (TopicSyntax) index.byId(current).orElseThrow().syntax();
            SymbolId scope = current;
            current = declaration.baseTopic()
                    .flatMap(base -> resolve(scope, base, Set.of(SymbolKind.TOPIC)).target()).orElse(null);
        }
        return List.of();
    }

    static Resolution resolution(java.util.Collection<SymbolId> candidates) {
        if (candidates.size() == 1) {
            return new Resolution(Status.BOUND, Optional.of(candidates.iterator().next()), List.of());
        }
        if (candidates.isEmpty()) {
            return new Resolution(Status.UNRESOLVED, Optional.empty(), List.of());
        }
        return new Resolution(Status.AMBIGUOUS, Optional.empty(),
                candidates.stream().sorted(Comparator.comparing(SymbolId::value)).toList());
    }

    enum Status {
        BOUND,
        UNRESOLVED,
        WRONG_KIND,
        AMBIGUOUS
    }

    record Resolution(Status status, Optional<SymbolId> target, List<SymbolId> candidates) {
        Resolution {
            Objects.requireNonNull(status, "status");
            target = Objects.requireNonNull(target, "target");
            candidates = List.copyOf(Objects.requireNonNull(candidates, "candidates"));
        }
    }

    private static final class ImportTargets {
        private ImportTargets() {
        }

        record Target(SymbolId target, boolean unqualified) {
            Target {
                Objects.requireNonNull(target, "target");
            }
        }
    }
}
