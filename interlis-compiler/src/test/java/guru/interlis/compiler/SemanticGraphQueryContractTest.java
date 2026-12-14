package guru.interlis.compiler;

import guru.interlis.compiler.query.LanguageQueries;
import guru.interlis.compiler.query.RenameRequest;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.*;
import guru.interlis.model.query.QueryResult;
import guru.interlis.model.query.SemanticQueries;
import guru.interlis.model.query.TypeRelations;
import guru.interlis.source.SourceText;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SemanticGraphQueryContractTest {
    private static final CancellationToken TOKEN = CancellationToken.none();

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void keepsMemberOrderAndTopicLocalRolesEvenWithAnInvalidRange(String edition) throws Exception {
        var fixtures = Path.of("../testdata/compiler/semantic-projection");
        var acceptedFile = "ordered-members-and-role-targets-" + edition + ".ili";
        var accepted = CompilerTestSupport.source("memory:/" + acceptedFile,
                Files.readString(fixtures.resolve(acceptedFile)));
        var complete = success(accepted, "F").schema().queries();
        assertMemberOrderAndRoleTargets(complete);
        var third = ref(complete, "F", "Child", "third");
        assertInstanceOf(NumericType.class,
                complete.graph().type(complete.graph().declaredType(third.symbol()).orElseThrow()).orElseThrow());

        var rejectedFile = "reversed-numeric-range-" + edition + ".ili";
        var broken = CompilerTestSupport.source("memory:/" + rejectedFile,
                Files.readString(fixtures.resolve(rejectedFile)));
        var rejected = assertInstanceOf(CompilationOutcome.Rejected.class, compile(broken, "F"));
        assertEquals(Set.of(RejectionReason.SOURCE_ERRORS), rejected.rejection().reasons());
        var diagnostic = rejected.analysis().requestDiagnostics().stream()
                .filter(item -> item.arguments().toString().contains("NUMERIC_BOUNDS")).findFirst().orElseThrow();
        assertEquals("10..0", broken.slice(diagnostic.primaryRange().orElseThrow()));
        var partial = rejected.analysis().queries();
        assertMemberOrderAndRoleTargets(partial);
        var invalid = ref(partial, "F", "Child", "third");
        assertInstanceOf(ErrorType.class,
                partial.graph().type(partial.graph().declaredType(invalid.symbol()).orElseThrow()).orElseThrow());
    }

    private static void assertMemberOrderAndRoleTargets(SemanticQueries queries) {
        var graph = queries.graph();
        var child = ref(queries, "F", "Child");
        assertEquals(List.of("first", "second", "third"), graph.effectiveMembers(child.symbol()).stream()
                .map(member -> name(queries, member.declaredSymbol())).toList());
        for (var topic : List.of("T", "U")) {
            var association = assertInstanceOf(AssociationSymbol.class,
                    graph.symbol(ref(queries, "F", topic, "Link").symbol()).orElseThrow());
            var roles = association.roles().stream()
                    .map(id -> assertInstanceOf(RoleSymbol.class, graph.symbol(id).orElseThrow())).toList();
            assertEquals(List.of("a", "b"), roles.stream().map(role -> role.name().value()).toList());
            assertEquals(List.of(ref(queries, "F", topic, "A").symbol()), roles.getFirst().targetRoots());
            assertEquals(List.of(ref(queries, "F", topic, "B").symbol()), roles.getLast().targetRoots());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void schemaQueriesDistinguishExcludedUnknownAndForeignHandles(String edition) {
        var source = CompilerTestSupport.source("memory:/selection.ili", "INTERLIS " + edition + ";\n" + """
                MODEL Good AT "x" VERSION "1" =
                  TOPIC T = CLASS C = value: TEXT; END C; END T;
                END Good.
                MODEL Other AT "x" VERSION "1" =
                  DOMAIN Amount = 0..9;
                  TOPIC T = CLASS C =
                    value: Amount;
                    MANDATORY CONSTRAINT DEFINED(value);
                  END C; END T;
                END Other.
                """);
        var good = success(source, "Good");
        var other = success(source, "Other");
        var full = good.analysis().queries();
        var excluded = good.schema().queries();
        var owner = ref(full, "Other", "T", "C");
        var field = ref(full, "Other", "T", "C", "value");
        var type = new TypeRef(full.snapshotId(), full.graph().declaredType(field.symbol()).orElseThrow());
        var expression = new ExpressionRef(full.snapshotId(), full.graph().expressions().iterator().next().id());
        var scope = new ScopeRef(full.snapshotId(), ScopeId.forOwner(owner.symbol()));
        var use = full.graph().references().stream().filter(r -> source.slice(r.range()).equals("Amount")).findFirst().orElseThrow();

        assertEquals(List.of("Good"), good.schema().rootModels().stream().map(r -> name(excluded, r.symbol())).toList());
        assertEquals(List.of("Other"), other.schema().rootModels().stream().map(r -> name(other.schema().queries(), r.symbol())).toList());
        for (var result : List.of(excluded.symbol(owner), excluded.declaredType(field), excluded.effectiveType(field),
                excluded.effectiveMembers(owner), excluded.membersOf(owner), excluded.type(type),
                excluded.expression(expression), excluded.resolveReference(use.id()), excluded.visibleSymbols(scope, new NamePrefix("")),
                new TypeRelations(excluded.graph()).resolveAliases(type))) {
            assertEquals(NotAnalyzedReason.OUTSIDE_SELECTION, assertInstanceOf(QueryResult.NotAnalyzed.class, result).reason());
        }
        assertTrue(excluded.rebindSymbol(owner.symbol()).isEmpty());
        var absent = new SymbolRef(full.snapshotId(), new SymbolId("absent"));
        for (var result : List.of(excluded.symbol(absent), excluded.declaredType(absent), excluded.effectiveType(absent),
                excluded.effectiveMembers(absent), excluded.membersOf(absent), excluded.resolveReference(new ReferenceId("absent")),
                excluded.type(new TypeRef(full.snapshotId(), new TypeId("absent"))),
                excluded.expression(new ExpressionRef(full.snapshotId(), new ExpressionId("absent"))))) {
            assertEquals(UnresolvedReason.UNKNOWN_ID, assertInstanceOf(QueryResult.Unresolved.class, result).reason());
        }
        assertThrows(SnapshotMismatchException.class, () -> other.schema().queries().symbol(owner));
        assertThrows(SnapshotMismatchException.class, () -> other.schema().queries().type(type));
        assertThrows(SnapshotMismatchException.class, () -> other.schema().queries().expression(expression));
        assertThrows(SnapshotMismatchException.class, () -> other.schema().queries().visibleSymbols(scope, new NamePrefix("")));
        var selectedOwner = ref(other.schema().queries(), "Other", "T", "C");
        assertEquals(List.of("value"), other.schema().queries().effectiveMembers(selectedOwner).known().orElseThrow()
                .stream().map(m -> name(other.schema().queries(), m.declaredSymbol())).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void effectiveMemberQueriesRequireTheCompleteBaseChain(String edition) {
        String body = """
                TOPIC T =
                  CLASS A %s = x: TEXT; END A;
                  CLASS B EXTENDS A = y: TEXT; END B;
                  CLASS C EXTENDS B = z: TEXT; END C;
                END T;
                """;
        var valid = success(model(edition, body.formatted("")), "M").schema().queries();
        assertEquals(List.of("x", "y", "z"), valid.effectiveMembers(ref(valid, "M", "T", "C")).known().orElseThrow()
                .stream().map(m -> name(valid, m.declaredSymbol())).toList());
        for (String invalid : List.of("EXTENDS Absent", "EXTENDS B")) {
            var source = model(edition, body.formatted(invalid));
            var rejected = assertInstanceOf(CompilationOutcome.Rejected.class, compile(source, "M"));
            assertTrue(rejected.rejection().reasons().contains(RejectionReason.SOURCE_ERRORS));
            var partial = rejected.analysis().queries();
            var owner = ref(partial, "M", "T", "C");
            assertEquals(NotAnalyzedReason.PENDING, assertInstanceOf(QueryResult.NotAnalyzed.class,
                    partial.effectiveMembers(owner)).reason());
            assertEquals(NotAnalyzedReason.PENDING, assertInstanceOf(QueryResult.NotAnalyzed.class,
                    partial.membersOf(owner)).reason());
            assertTrue(partial.graph().effectiveMembers(owner.symbol()).stream()
                    .anyMatch(m -> name(partial, m.declaredSymbol()).equals("z")));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void enumDefinitionAndRenameUseTheWrittenLeafToken(String edition) {
        var source = model(edition, """
                DOMAIN Palette = (warm(common, other), cold(common));
                DOMAIN Detail EXTENDS Palette = (warm.common(extra));
                TOPIC T = CLASS C =
                  base: Palette;
                  detail: Detail;
                  MANDATORY CONSTRAINT base == #warm. /* gap */ common;
                  MANDATORY CONSTRAINT detail == #warm.common.extra;
                END C; END T;
                """);
        var analysis = success(source, "M").analysis();
        var queries = LanguageQueries.create();
        int declaration = source.text().indexOf("warm(common") + "warm(".length();
        int reference = source.text().indexOf("common;", source.text().indexOf("/* gap */"));
        int extension = source.text().indexOf("common(extra)");
        for (int offset : List.of(declaration + 1, reference + "common".length() - 1)) {
            var definition = queries.definition(analysis, source.range(offset, offset), TOKEN).known().orElseThrow();
            assertEquals(source.range(declaration, declaration + "common".length()), definition.nameRange());
        }
        var extensionDefinition = queries.definition(analysis, source.range(extension + 2, extension + 2), TOKEN).known().orElseThrow();
        assertEquals(source.range(extension, extension + "common".length()), extensionDefinition.nameRange());

        int extra = source.text().lastIndexOf("extra");
        var occurrence = queries.symbolAt(analysis, source.range(extra + 3, extra + 3), TOKEN).known().orElseThrow();
        var plan = queries.planRename(analysis, new RenameRequest(occurrence, "another", Map.of(source.id(), source.revision())), TOKEN);
        assertTrue(plan.complete(), plan.toString());
        assertEquals(List.of("extra", "extra"), plan.edits().getFirst().edits().stream().map(e -> source.slice(e.range())).toList());

        for (int offset : List.of(reference + 1, source.text().indexOf("warm.common.extra") + 1)) {
            var target = queries.symbolAt(analysis, source.range(offset, offset), TOKEN).known().orElseThrow();
            var rename = queries.planRename(analysis, new RenameRequest(target, "renamed",
                    Map.of(source.id(), source.revision())), TOKEN);
            assertTrue(rename.complete(), rename.toString());
            assertEquals(4, rename.edits().getFirst().edits().size());
            var updated = new StringBuilder(source.text());
            for (var edit : rename.edits().getFirst().edits()) {
                updated.replace(edit.range().startOffset(), edit.range().endOffset(), edit.replacement());
            }
            success(new SourceText(source.id(), source.revision(), updated.toString()), "M");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIST", "BAG"})
    void qualifiedEnumExtensionResolvesToTheInheritedCollectionElement(String kind) {
        var source = model("2.4", """
                DOMAIN Other = (sun(pale, dark), moon);
                TOPIC T =
                  CLASS Base =
                    values : %1$s OF (sun(pale, dark), moon);
                  END Base;
                  CLASS Derived EXTENDS Base =
                    values (EXTENDED) : %1$s OF (sun.pale(gold));
                  END Derived;
                END T;
                """.formatted(kind));
        var analysis = success(source, "M").analysis();
        int reference = source.text().indexOf("sun.pale") + 1;
        int declaration = source.text().indexOf("sun(", source.text().indexOf("CLASS Base"));
        var definition = LanguageQueries.create().definition(analysis, source.range(reference, reference), TOKEN)
                .known().orElseThrow();
        assertEquals(source.range(declaration, declaration + "sun".length()), definition.nameRange());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void pathsAndRelationsExposeAddressableIntermediateTypes(String edition) {
        var source = model(edition, """
                UNIT Length (ABSTRACT); AreaLength (ABSTRACT) EXTENDS Length; Step [st] EXTENDS AreaLength;
                UNIT Twice [tw] = 2 [st];
                DOMAIN Wide = 0..9; Narrow = 0..4;
                TOPIC T =
                  STRUCTURE Entry = value: MANDATORY BOOLEAN; END Entry;
                  CLASS Holder =
                    entries: LIST {0..3} OF Entry;
                    horizontal: HALIGNMENT;
                    vertical: VALIGNMENT;
                    MANDATORY CONSTRAINT DEFINED(entries[FIRST]->value);
                  END Holder;
                END T;
                """);
        var queries = success(source, "M").schema().queries();
        var graph = queries.graph();
        var path = graph.expressions().stream().filter(PathExpression.class::isInstance).map(PathExpression.class::cast)
                .findFirst().orElseThrow();
        assertEquals(List.of(PathStep.AttributeStep.class, PathStep.IndexStep.class, PathStep.AttributeStep.class),
                path.path().steps().stream().map(Object::getClass).toList());
        var values = path.path().values();
        assertEquals(List.of(Cardinality.of(0, 3), Cardinality.of(0, 1), Cardinality.exactly(1)),
                values.stream().map(v -> v.cardinality().orElseThrow()).toList());
        assertEquals(TypeKind.REFERENCE, graph.type(values.getFirst().inputType().orElseThrow()).orElseThrow().kind());
        assertEquals(List.of(TypeKind.COLLECTION, TypeKind.STRUCTURE_VALUE, TypeKind.BOOLEAN),
                values.stream().map(v -> graph.type(v.outputType().orElseThrow()).orElseThrow().kind()).toList());
        assertEquals(values.get(0).outputType(), values.get(1).inputType());
        assertEquals(values.get(1).outputType(), values.get(2).inputType());
        assertEquals(Optional.of(path.typeId()), values.getLast().outputType());
        assertEquals(List.of("false", "true"), assertInstanceOf(BooleanType.class, graph.type(path.typeId()).orElseThrow()).values());
        assertEquals(List.of("Left", "Center", "Right"), assertInstanceOf(AlignmentType.class,
                queries.declaredType(ref(queries, "M", "T", "Holder", "horizontal")).known().orElseThrow()).values());
        assertEquals(List.of("Top", "Cap", "Half", "Base", "Bottom"), assertInstanceOf(AlignmentType.class,
                queries.declaredType(ref(queries, "M", "T", "Holder", "vertical")).known().orElseThrow()).values());

        var wide = new TypeRef(graph.snapshotId(), ((DomainSymbol) graph.symbol(ref(queries, "M", "Wide").symbol()).orElseThrow()).typeId());
        var narrow = new TypeRef(graph.snapshotId(), ((DomainSymbol) graph.symbol(ref(queries, "M", "Narrow").symbol()).orElseThrow()).typeId());
        var relations = new TypeRelations(graph);
        for (var relation : List.of(relations.canAssign(wide, narrow, AssignmentContext.NORMAL),
                relations.canExtend(wide, narrow, ExtensionContext.DOMAIN_EXTENSION, graph.languageVersions().iterator().next()))) {
            var rejected = relation.known().orElseThrow();
            assertEquals(RelationDecision.DISALLOWED, rejected.decision());
            assertEquals(List.of(wide.type(), narrow.type()), rejected.related());
            assertTrue(rejected.related().stream().allMatch(id -> graph.type(id).isPresent()));
        }
        assertEquals(RelationDecision.ALLOWED, relations.canAssign(narrow, wide, AssignmentContext.NORMAL).known().orElseThrow().decision());
        var unit = (UnitSymbol) graph.symbol(ref(queries, "M", "st").symbol()).orElseThrow();
        var chain = new java.util.ArrayList<String>();
        for (UnitSymbol current = unit; current != null; current = current.base().flatMap(graph::symbol).map(UnitSymbol.class::cast).orElse(null)) {
            chain.add(current.bindingName().orElseThrow());
        }
        assertEquals(List.of("st", "AreaLength", "Length", "ANYUNIT"), chain);
        var derived = (UnitSymbol) graph.symbol(ref(queries, "M", "tw").symbol()).orElseThrow();
        assertEquals(unit.base(), derived.base());
        assertEquals(Optional.of(unit.id()), derived.derivedFrom());
        assertTrue(graph.references().stream().anyMatch(r -> r.usage() == ReferenceUsage.BASE_TYPE
                && source.slice(r.range()).equals("AreaLength")));
        assertTrue(graph.references().stream().anyMatch(r -> r.usage() == ReferenceUsage.TYPE_USE
                && source.slice(r.range()).equals("st")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void inspectionFailurePointsToItsStepAndKeepsItsInputType(String edition) {
        var source = model(edition, """
                TOPIC T =
                  STRUCTURE Entry = value: TEXT; END Entry;
                  CLASS Holder = entries: BAG OF Entry; END Holder;
                  VIEW V INSPECTION OF entry~Holder->entries; =
                    wrong := THISAREA->value;
                  END V;
                END T;
                """);
        var rejected = assertInstanceOf(CompilationOutcome.Rejected.class, compile(source, "M"));
        var diagnostic = rejected.analysis().diagnostics().stream()
                .filter(d -> d.arguments().stream().anyMatch(a -> a instanceof guru.interlis.diagnostics.DiagnosticArgument.TextArgument t
                        && t.value().endsWith("/VIEW_INSPECTION_CONTEXT"))).findFirst().orElseThrow();
        assertEquals("THISAREA", source.slice(diagnostic.primaryRange().orElseThrow()));
        var failed = rejected.analysis().semanticGraph().expressions().stream().filter(PathExpression.class::isInstance)
                .map(PathExpression.class::cast).filter(path -> path.typeState() == ExpressionTypeState.ERROR)
                .findFirst().orElseThrow();
        assertInstanceOf(PathStep.UnresolvedStep.class, failed.path().steps().getFirst());
        assertTrue(failed.path().values().getFirst().inputType().isPresent());
        assertTrue(failed.path().values().getFirst().outputType().isEmpty());
        assertTrue(failed.path().values().getFirst().cardinality().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void predefinedMetadataInheritanceRetainsEveryDeclaringOwner(String edition) {
        var source = model(edition, """
                TOPIC T =
                  CLASS Local EXTENDS INTERLIS.TIMESYSTEMS.TIMEOFDAYSYS = END Local;
                END T;
                """);
        var queries = success(source, "M").schema().queries();
        var graph = queries.graph();
        for (String timeClass : List.of("CALENDAR", "TIMEOFDAYSYS")) {
            var owner = ref(queries, "INTERLIS", "TIMESYSTEMS", timeClass);
            var member = queries.effectiveMembers(owner).known().orElseThrow().getFirst();
            var path = member.inheritancePath().stream().map(id -> ((Origin.PredefinedOrigin)
                    graph.symbol(id).orElseThrow().origin()).key()).toList();
            assertEquals(List.of("INTERLIS.METAOBJECT", "INTERLIS.REFSYSTEM", "INTERLIS.SCALSYSTEM",
                    "INTERLIS.TIMESYSTEMS." + timeClass), path);
            assertEquals("Name", name(queries, member.declaredSymbol()));
            assertEquals(EffectiveMemberOrigin.INHERITED, member.origin());
            assertEquals(0, member.position());
        }
        var standard = ref(queries, "INTERLIS", "TIMESYSTEMS");
        assertEquals(List.of("CALENDAR", "TIMEOFDAYSYS"), queries.membersOf(standard).known().orElseThrow().stream()
                .map(r -> graph.symbol(r.symbol()).orElseThrow().bindingName().orElseThrow()).toList());
    }

    private static SourceText model(String edition, String body) {
        return CompilerTestSupport.source("memory:/model.ili", "INTERLIS " + edition
                + "; MODEL M AT \"x\" VERSION \"1\" =\n" + body + "\nEND M.");
    }

    private static CompilationOutcome compile(SourceText source, String root) {
        return CompilerEngines.create().compile(CompilerTestSupport.request(List.of(root), Map.of(source.id(), source),
                List.of(), CompilerOptions.defaults()), TOKEN);
    }

    private static CompilationOutcome.Succeeded success(SourceText source, String root) {
        var outcome = compile(source, root);
        return assertInstanceOf(CompilationOutcome.Succeeded.class, outcome,
                () -> outcome instanceof CompilationOutcome.Rejected r ? r.analysis().diagnostics().toString() : outcome.toString());
    }

    private static SymbolRef ref(SemanticQueries queries, String... name) {
        return queries.findQualifiedName(QualifiedName.of(name)).getFirst();
    }

    private static String name(SemanticQueries queries, SymbolId id) {
        return queries.graph().symbol(id).orElseThrow().name().value();
    }
}
