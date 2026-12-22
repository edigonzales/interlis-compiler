package guru.interlis.compiler;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The type namespace includes structures, functions and units, even when never referenced. */
class ScopeNamespaceContractTest {
    private static CompilationRequest request(String version,String body) {
        var source=CompilerTestSupport.source("memory:/namespaces.ili","INTERLIS "+version+";CONTRACTED MODEL F AT \"x\" VERSION \"1\"="+body+"END F.");
        return CompilerTestSupport.request(List.of("F"),Map.of(source.id(),source),List.of(),CompilerOptions.defaults());
    }
    @Test void duplicateTypeNamesAreRejectedInEveryDeclaredScopeEvenWithoutAnyUse() {
        for(String version:List.of("2.3","2.4"))for(String declarations:List.of(
                "STRUCTURE S=END S;STRUCTURE S=END S;",
                "STRUCTURE S=END S;DOMAIN S=TEXT;",
                "CLASS S(ABSTRACT)=END S;STRUCTURE S=END S;",
                "UNIT S;DOMAIN S=TEXT;",
                "FUNCTION S(a:TEXT):TEXT;DOMAIN S=TEXT;"))for(String body:List.of(declarations,"TOPIC T="+declarations+"END T;")) {
            var out=assertInstanceOf(CompilationOutcome.Rejected.class,CompilerEngines.create().compile(request(version,body),CancellationToken.none()),version+body);
            assertEquals(Set.of(RejectionReason.SOURCE_ERRORS),out.rejection().reasons());
            assertTrue(out.analysis().diagnostics().stream().anyMatch(d->d.code().value().equals("ILI-SEM-0010")&&d.arguments().toString().contains("SCOPE_TYPE_NAME_UNIQUE")),out.analysis().diagnostics().toString());
        }
    }

    @Test
    void publishedDatasetIndexBindsAllThreeQualifiedBasesToTheModelStructure() throws Exception {
        for (String version : List.of("2018-11-21", "2022-10-10")) {
            var file = Path.of("../interlis-repository/src/main/resources/guru/interlis/repository",
                    version, "DatasetIdx16.ili");
            var bytes = Files.readAllBytes(file);
            var hash = version.equals("2018-11-21")
                    ? "aa1fd3c72a2a94cdb2b64275b9092c2409023c21ccfa7152fa64167c96866388"
                    : "6669a63a45eb217f363d9003ba9904b7793906844d732530a1f679eeecd17569";
            assertEquals(hash, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            var source = CompilerTestSupport.source(file.toUri().toString(), new String(bytes, StandardCharsets.UTF_8));
            var request = CompilerTestSupport.request(List.of("DatasetIdx16"), Map.of(source.id(), source),
                    List.of(), CompilerOptions.defaults());
            var schema = successful(request);
            var queries = schema.queries();
            var base = queries.findQualifiedName(QualifiedName.of("DatasetIdx16", "Metadata")).getFirst();
            assertInstanceOf(StructureSymbol.class, queries.symbol(base).known().orElseThrow());
            var topic = QualifiedName.of("DatasetIdx16", "DataIndex");
            var local = queries.findQualifiedName(topic.child("Metadata")).getFirst();
            assertNotEquals(base, local);
            for (var name : List.of("Metadata", "DatasetMetadata", "BasketMetadata")) {
                var ref = queries.findQualifiedName(topic.child(name)).getFirst();
                var symbol = queries.symbol(ref).known().orElseThrow();
                var parent = name.equals("BasketMetadata")
                        ? assertInstanceOf(StructureSymbol.class, symbol).baseType()
                        : assertInstanceOf(ClassSymbol.class, symbol).baseType();
                assertEquals(Optional.of(base.symbol()), parent);
                assertEquals(queries.findQualifiedName(QualifiedName.of("DatasetIdx16", "Metadata", "id"))
                        .getFirst().symbol(), schema.semanticGraph().effectiveMembers(ref.symbol()).getFirst().declaredSymbol());
            }
            var scope = new ScopeRef(schema.snapshotId(), ScopeId.forOwner(local.symbol()));
            assertEquals(List.of(local), queries.visibleSymbols(scope, new NamePrefix("Metadata")).known().orElseThrow());
            assertEquals(3, queries.referencesTo(base).stream().filter(r -> r.usage() == ReferenceUsage.BASE_TYPE).count());
        }
    }

    private static CompiledSchema successful(CompilationRequest request) {
        var outcome = CompilerEngines.create().compile(request, CancellationToken.none());
        return assertInstanceOf(CompilationOutcome.Succeeded.class, outcome,
                () -> outcome instanceof CompilationOutcome.Rejected rejected
                        ? rejected.analysis().diagnostics().toString() : outcome.toString()).schema();
    }

    @Test
    void publishedIlisMeta16KeepsBasketOidDomainAndAssociationDistinct() throws Exception {
        var model = Path.of("../testdata/conformance/metamodel/IlisMeta16.ili");
        var source = CompilerTestSupport.source(model.toAbsolutePath().normalize().toUri().toString(), Files.readString(model));
        var request = CompilerTestSupport.request(List.of("IlisMeta16"), Map.of(source.id(), source),
                List.of(), CompilerOptions.defaults());
        var schema = successful(request);
        var queries = schema.queries();
        var domain = queries.findQualifiedName(QualifiedName.of("IlisMeta16", "BasketOID")).getFirst();
        assertInstanceOf(DomainSymbol.class, queries.symbol(domain).known().orElseThrow());
        var topicRef = queries.findQualifiedName(QualifiedName.of("IlisMeta16", "ModelData")).getFirst();
        var topic = assertInstanceOf(TopicSymbol.class, queries.symbol(topicRef).known().orElseThrow());
        var associationRef = queries.findQualifiedName(QualifiedName.of("IlisMeta16", "ModelData", "BasketOID")).getFirst();
        var association = assertInstanceOf(AssociationSymbol.class, queries.symbol(associationRef).known().orElseThrow());
        assertEquals(List.of("ForDataUnit", "Oid"), association.roles().stream()
                .map(id -> schema.semanticGraph().symbol(id).orElseThrow().name().value()).toList());
        var basketRule = topic.header().oidRules().stream().filter(rule -> rule.basket()).findFirst().orElseThrow();
        assertEquals(Optional.of(domain.symbol()), basketRule.domain());
    }

    @Test
    void laterClassDoesNotHideAnEarlierBasketOidReference() {
        for (var version : List.of("2.3", "2.4")) {
            var schema = successful(request(version, """
                    DOMAIN Id = OID TEXT;
                    TOPIC T =
                      BASKET OID AS Id;
                      CLASS Id = END Id;
                    END T;
                    """));
            var queries = schema.queries();
            var domain = queries.findQualifiedName(QualifiedName.of("F", "Id")).getFirst();
            var topic = queries.findQualifiedName(QualifiedName.of("F", "T")).getFirst();
            var rule = queries.symbol(topic).known().orElseThrow().header().oidRules().getFirst();
            assertTrue(rule.basket());
            assertEquals(Optional.of(domain.symbol()), rule.domain());
        }
    }

    @Test
    void topicAssociationCanHideAModelDomainButCannotDuplicateALocalDomain() {
        String topic = """
                TOPIC T =
                  %s
                  CLASS A = END A;
                  CLASS B = END B;
                  ASSOCIATION Id = a -- A; b -- B; END Id;
                END T;
                """;
        for (var version : List.of("2.3", "2.4")) {
            successful(request(version, "DOMAIN Id = OID TEXT;" + topic.formatted("")));
            var sameScope = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create().compile(
                    request(version, topic.formatted("DOMAIN Id = OID TEXT;")), CancellationToken.none()));
            assertTrue(sameScope.analysis().requestDiagnostics().stream()
                    .anyMatch(diagnostic -> diagnostic.arguments().toString().contains("SCOPE_TYPE_NAME_UNIQUE")));
        }
    }
    @Test void typeAndRuntimeParameterNamesRemainDifferentNamespaces() {
        for(String version:List.of("2.3","2.4"))assertInstanceOf(CompilationOutcome.Succeeded.class,CompilerEngines.create().compile(request(version,"DOMAIN Value=TEXT;PARAMETER Value:TEXT;TOPIC T=CLASS C=Value:TEXT;END C;END T;"),CancellationToken.none()));
    }
    @Test void ambiguousBaseKeepsOneReferenceAfterTheFinalReferenceWalk() {
        for (String version : List.of("2.3", "2.4")) {
            var result = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create().compile(
                    request(version, "TOPIC T=CLASS A=END A;CLASS A=END A;CLASS B EXTENDS A=END B;END T;"),
                    CancellationToken.none()));
            var graph = result.analysis().semanticGraph();
            var uses = graph.references().stream().filter(ref -> ref.usage() == ReferenceUsage.BASE_TYPE).toList();
            assertEquals(1, uses.size());
            var resolution = assertInstanceOf(BindingResolution.UnresolvedTarget.class, uses.getFirst().resolution());
            assertEquals(UnresolvedReason.AMBIGUOUS_NAME, resolution.reason());
            assertEquals(graph.symbols().stream().filter(symbol -> symbol.name().value().equals("A"))
                    .map(symbol -> symbol.id()).sorted(Comparator.comparing(SymbolId::value)).toList(),
                    resolution.candidates());
        }
    }
    @Test void anonymousAssociationsDoNotInventCollidingUserTypeNames() {
        for(String version:List.of("2.3","2.4")) {
            var out=CompilerEngines.create().compile(request(version,
                "TOPIC Base=OID AS INTERLIS.UUIDOID;CLASS A=END A;CLASS B=END B;ASSOCIATION=a--A;b--B;END;ASSOCIATION=c--A;d--B;END;END Base;"
                +"TOPIC Child EXTENDS Base=ASSOCIATION=e--A;f--B;END;END Child;"),CancellationToken.none());
            assertInstanceOf(CompilationOutcome.Succeeded.class,out,()->out instanceof CompilationOutcome.Rejected rejected?rejected.analysis().diagnostics().toString():out.toString());
        }
    }
    @Test
    void localTypeNamesHideOuterTypesAcrossDeclarationKinds() {
        for (var version : List.of("2.3", "2.4")) {
            for (var body : List.of("DOMAIN X=TEXT;TOPIC T=CLASS X=END X;END T;",
                    "TOPIC T=CLASS U=END U;END T;TOPIC U=END U;",
                    "UNIT X;TOPIC T=DOMAIN X=TEXT;END T;")) {
                var schema = successful(request(version, body));
                var queries = schema.queries();
                var topic = queries.findQualifiedName(QualifiedName.of("F", "T")).getFirst();
                var local = queries.membersOf(topic).known().orElseThrow().getFirst();
                var name = queries.symbol(local).known().orElseThrow().name().value();
                var scope = new ScopeRef(schema.snapshotId(), ScopeId.forOwner(topic.symbol()));
                assertEquals(List.of(local), queries.visibleSymbols(scope, new NamePrefix(name)).known()
                        .orElseThrow().stream().filter(ref -> queries.symbol(ref).known().orElseThrow()
                                .name().value().equals(name)).toList());
            }
            var schema = successful(request(version, """
                    STRUCTURE Metadata = END Metadata;
                    DOMAIN Label = TEXT*10;
                    TOPIC T =
                      CLASS Before = a : Metadata; END Before;
                      STRUCTURE Metadata = END Metadata;
                      DOMAIN Label = TEXT*40;
                      CLASS Record =
                        outerValue : F.Metadata;
                        innerValue : Metadata;
                        outerLabel : F.Label;
                        innerLabel : Label;
                      END Record;
                    END T;
                    """));
            var graph = schema.semanticGraph();
            for (var pair : Map.of("Before.a", "F.Metadata", "Record.outerValue", "F.Metadata",
                    "Record.innerValue", "F.T.Metadata", "Record.outerLabel", "F.Label",
                    "Record.innerLabel", "F.T.Label").entrySet()) {
                var ref = schema.queries().findQualifiedName(QualifiedName.of(("F.T." + pair.getKey()).split("[.]"))).getFirst();
                var attribute = assertInstanceOf(AttributeSymbol.class, schema.queries().symbol(ref).known().orElseThrow());
                var type = graph.type(attribute.declaredType()).orElseThrow();
                var target = type instanceof StructureValueType structure ? structure.target().orElseThrow()
                        : assertInstanceOf(DomainReferenceType.class, type).targetDomain();
                assertEquals(schema.queries().findQualifiedName(QualifiedName.of(pair.getValue().split("[.]")))
                        .getFirst().symbol(), target, pair.getKey());
            }
        }
    }

    @Test
    void aHiddenDomainCannotBeUsedThroughALocalClassOfTheSameName() {
        for (var version : List.of("2.3", "2.4")) {
            String body = "DOMAIN X=TEXT;TOPIC T=CLASS X=END X;CLASS C=value:%s;END C;END T;";
            successful(request(version, body.formatted("F.X")));
            var rejected = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create()
                    .compile(request(version, body.formatted("X")), CancellationToken.none()));
            var analysis = rejected.analysis();
            var local = analysis.queries().findQualifiedName(QualifiedName.of("F", "T", "X")).getFirst();
            var reference = analysis.semanticGraph().references().stream()
                    .filter(r -> r.usage() == ReferenceUsage.TYPE_USE).findFirst().orElseThrow();
            var unresolved = assertInstanceOf(BindingResolution.UnresolvedTarget.class, reference.resolution());
            assertEquals(List.of(local.symbol()), unresolved.candidates());
        }
    }

    @Test
    void inheritedTypeNamesStillRequireExplicitExtension() {
        for (var version : List.of("2.3", "2.4")) {
            var body = "TOPIC Base=STRUCTURE S=END S;END Base;TOPIC Child EXTENDS Base=STRUCTURE S=END S;END Child;";
            var out = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create()
                    .compile(request(version, body), CancellationToken.none()));
            assertEquals(Set.of(RejectionReason.SOURCE_ERRORS), out.rejection().reasons());
            var diagnostics = out.analysis().requestDiagnostics();
            assertEquals(1, diagnostics.size());
            assertEquals("ILI-SEM-0010", diagnostics.getFirst().code().value());
            assertTrue(diagnostics.getFirst().arguments().toString().contains("SCOPE_INHERITED_TYPE_NAME"));
        }
    }

    @Test
    void duplicateClassesAndTopicsStillConflictInTheirDeclaringScope() {
        for (var version : List.of("2.3", "2.4")) {
            for (var body : List.of(
                    "TOPIC T = CLASS T = END T; CLASS T = END T; END T;",
                    "TOPIC T = END T; TOPIC T = END T;")) {
                var result = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create()
                        .compile(request(version, body), CancellationToken.none()));
                assertTrue(result.analysis().requestDiagnostics().stream().anyMatch(diagnostic ->
                        diagnostic.code().value().equals("ILI-SEM-0010")
                                && diagnostic.arguments().toString().contains("SCOPE_TYPE_NAME_UNIQUE")));
            }
        }
    }

    @Test
    void duplicateClassesHaveOneDeclarationDiagnosticWithTheOriginalLocation() {
        for (String version : List.of("2.3", "2.4")) {
            var result = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create().compile(
                    request(version, "TOPIC T = CLASS A = END A; CLASS A = END A; END T;"),
                    CancellationToken.none()));
            var source = result.analysis().syntaxSnapshots().values().iterator().next().source();
            var diagnostics = result.analysis().requestDiagnostics();
            assertEquals(1, diagnostics.size(), diagnostics.toString());
            var conflict = diagnostics.getFirst();
            assertTrue(conflict.arguments().toString().contains("SCOPE_TYPE_NAME_UNIQUE"));
            assertEquals(source.text().lastIndexOf("CLASS A"), conflict.primaryRange().orElseThrow().startOffset());
            int originalName = source.text().indexOf("CLASS A") + "CLASS ".length();
            assertEquals(List.of(source.range(originalName, originalName + 1)),
                    conflict.relatedLocations().stream().map(location -> location.range()).toList());
        }
    }

    @Test
    void aLocalDuplicateCannotBecomeAnOverride() {
        for (String version : List.of("2.3", "2.4")) {
            for (String owner : List.of("CLASS Item =", "STRUCTURE Item =",
                    "ASSOCIATION Item = first -- A; second -- B;")) {
                String declarations = "TOPIC T = CLASS A = END A; CLASS B = END B; " + owner;
                var result = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create().compile(
                        request(version, declarations + "value: TEXT; value (EXTENDED): TEXT; END Item; END T;"),
                        CancellationToken.none()));
                assertEquals(Set.of(RejectionReason.SOURCE_ERRORS), result.rejection().reasons());
                var conflict = result.analysis().requestDiagnostics().stream()
                        .filter(d -> d.arguments().toString().contains("SCOPE_ATTRIBUTE_NAME_UNIQUE"))
                        .findFirst().orElseThrow();
                var source = result.analysis().syntaxSnapshots().values().iterator().next().source();
                assertEquals("value", source.slice(conflict.relatedLocations().getFirst().range()));
                var graph = result.analysis().semanticGraph();
                var attributes = graph.qualifiedNames().get(QualifiedName.of("F", "T", "Item", "value"));
                assertEquals(2, attributes.size());
                for (var id : attributes) assertTrue(assertInstanceOf(AttributeSymbol.class,
                        graph.symbol(id).orElseThrow()).overrides().isEmpty());
            }
            var result = assertInstanceOf(CompilationOutcome.Rejected.class, CompilerEngines.create().compile(
                    request(version, "TOPIC T = CLASS A = END A; CLASS B = END B; "
                            + "ASSOCIATION Item = value -- A; second -- B; value (EXTENDED): TEXT; END Item; END T;"),
                    CancellationToken.none()));
            assertTrue(result.analysis().requestDiagnostics().stream()
                    .anyMatch(d -> d.arguments().toString().contains("ROLE_ATTRIBUTE_CONFLICT")));
            var graph = result.analysis().semanticGraph();
            var members = graph.qualifiedNames().get(QualifiedName.of("F", "T", "Item", "value"));
            assertEquals(2, members.size());
            var attribute = members.stream().map(id -> graph.symbol(id).orElseThrow())
                    .filter(AttributeSymbol.class::isInstance).map(AttributeSymbol.class::cast).findFirst().orElseThrow();
            assertTrue(attribute.overrides().isEmpty());
        }
    }

    @Test
    void classMayShareItsOwnTopicName() {
        for (var version : List.of("2.3", "2.4")) {
            var result = CompilerEngines.create().compile(request(version, """
                    TOPIC Building =
                      CLASS Building = END Building;
                      CLASS Special EXTENDS Building = END Special;
                    END Building;
                    TOPIC Other =
                      DEPENDS ON Building;
                    END Other;
                    """), CancellationToken.none());
            var schema = assertInstanceOf(CompilationOutcome.Succeeded.class, result,
                    () -> result instanceof CompilationOutcome.Rejected rejected
                            ? rejected.analysis().diagnostics().toString() : result.toString()).schema();
            var queries = schema.queries();
            var topic = queries.findQualifiedName(guru.interlis.model.QualifiedName.of("F", "Building")).getFirst();
            var building = queries.findQualifiedName(guru.interlis.model.QualifiedName.of("F", "Building", "Building")).getFirst();
            var special = queries.findQualifiedName(guru.interlis.model.QualifiedName.of("F", "Building", "Special")).getFirst();
            var other = queries.findQualifiedName(guru.interlis.model.QualifiedName.of("F", "Other")).getFirst();
            assertEquals(Optional.of(building.symbol()),
                    assertInstanceOf(guru.interlis.model.ClassSymbol.class,
                            queries.symbol(special).known().orElseThrow()).baseType());
            assertEquals(List.of(topic.symbol()),
                    assertInstanceOf(guru.interlis.model.TopicSymbol.class,
                            queries.symbol(other).known().orElseThrow()).dependencies());
        }
    }

    @Test void qualifiedOuterReferencesAndExplicitInheritedExtensionsKeepTheirActualTargets() {
        for(String version:List.of("2.3","2.4")) {
            var out=assertInstanceOf(CompilationOutcome.Succeeded.class,CompilerEngines.create().compile(request(version,"DOMAIN X=TEXT;TOPIC Base=STRUCTURE S=value:F.X;END S;END Base;TOPIC Child EXTENDS Base=STRUCTURE S(EXTENDED)=other:BOOLEAN;END S;END Child;"),CancellationToken.none()));
            var graph=out.schema().semanticGraph();var domain=out.schema().queries().findQualifiedName(guru.interlis.model.QualifiedName.of("F","X")).getFirst();
            var attribute=(guru.interlis.model.AttributeSymbol)out.schema().queries().symbol(out.schema().queries().findQualifiedName(guru.interlis.model.QualifiedName.of("F","Base","S","value")).getFirst()).known().orElseThrow();
            assertEquals(domain.symbol(),((guru.interlis.model.DomainReferenceType)graph.type(attribute.declaredType()).orElseThrow()).targetDomain());
            var base=out.schema().queries().findQualifiedName(guru.interlis.model.QualifiedName.of("F","Base","S")).getFirst();
            var child=(guru.interlis.model.StructureSymbol)out.schema().queries().symbol(out.schema().queries().findQualifiedName(guru.interlis.model.QualifiedName.of("F","Child","S")).getFirst()).known().orElseThrow();
            assertEquals(Optional.of(base.symbol()),child.baseType());
            assertEquals(List.of("value","other"),graph.effectiveMembers(child.id()).stream().map(m->graph.symbol(m.declaredSymbol()).orElseThrow().name().value()).toList());
        }
    }
}
