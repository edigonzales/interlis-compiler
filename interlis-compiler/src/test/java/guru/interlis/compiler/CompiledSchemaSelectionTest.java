package guru.interlis.compiler;

import guru.interlis.diagnostics.DiagnosticArgument;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.Origin;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.ScopeId;
import guru.interlis.model.SymbolRef;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.SyntaxSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Only the requested closure may appear in a successful CompiledSchema. */
class CompiledSchemaSelectionTest {
    private static final String BASE = """
            INTERLIS 2.4;
            MODEL Base AT "https://example.interlis.ch" VERSION "1.0" =
              DOMAIN Count = 0..999;
              TOPIC Common =
                CLASS BaseBuilding =
                  height : Count;
                END BaseBuilding;
              END Common;
            END Base.
            """;
    private static final String SURVEY = """
            INTERLIS 2.4;
            MODEL Survey AT "https://example.interlis.ch" VERSION "1.0" =
              IMPORTS Base;
              TOPIC Data =
                DEPENDS ON Base.Common;
                CLASS Building EXTENDS Base.Common.BaseBuilding =
                  height (EXTENDED) : Base.Count;
                END Building;
              END Data;
            END Survey.
            """;
    private static final String UNRELATED_BROKEN = """
            INTERLIS 2.4;
            MODEL Unrelated AT "https://example.interlis.ch" VERSION "1.0" =
              TOPIC Data =
                CLASS Broken =
                  value : ;
                END Broken;
              END Data;
            END Unrelated.
            GARBAGE
            """;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void referenceOccurrencesBelongToTheSelectedModels(boolean sharedSource) {
        String header = "INTERLIS 2.4;\n";
        String rootModel = """
                MODEL Root AT "x" VERSION "1" =
                  IMPORTS Base;
                  STRUCTURE Holder = label : INTERLIS.NAME; value : Base.D; END Holder;
                END Root.
                """;
        String otherModel = """
                MODEL Other AT "x" VERSION "1" =
                  STRUCTURE Holder = label : INTERLIS.NAME; END Holder;
                END Other.
                """;
        var root = source("root.ili", header + rootModel + (sharedSource ? otherModel : ""));
        var other = sharedSource ? root : source("other.ili", header + otherModel);
        var base = source("base.ili", header + """
                MODEL Base AT "x" VERSION "1" =
                  DOMAIN D = TEXT;
                  STRUCTURE Holder = label : INTERLIS.NAME; END Holder;
                END Base.
                """);
        var sources = new LinkedHashMap<SourceId, SourceText>();
        for (var source : List.of(root, other, base)) sources.put(source.id(), source);
        var binding = CompilerTestSupport.binding(CompilerTestSupport.parse(root), "Base", base,
                CompilerTestSupport.parse(base));
        var options = CompilerOptions.defaults();
        var request = CompilerTestSupport.request(List.of("Root"), sources, List.of(binding), options);
        var engine = CompilerEngines.create();
        var token = CancellationToken.none();
        var outcome = engine.compile(request, token);
        var success = assertInstanceOf(CompilationOutcome.Succeeded.class, outcome, () -> outcome instanceof CompilationOutcome.Rejected rejected
                        ? rejected.analysis().diagnostics().toString() : outcome.toString());
        var schema = success.schema();
        var graph = schema.semanticGraph();
        var fullGraph = success.analysis().semanticGraph();
        var nameRef = graph.references().stream().filter(ref -> sources.get(ref.range().source()).slice(ref.range()).equals("INTERLIS.NAME"))
                .findFirst().orElseThrow();
        var name = nameRef.segments().getLast().target().orElseThrow();
        var handle = new SymbolRef(schema.snapshotId(), name);
        var fullRefs = fullGraph.references().stream().filter(ref -> sources.get(ref.range().source()).slice(ref.range()).equals("INTERLIS.NAME")).toList();
        assertEquals(3, fullRefs.size());
        var expected = fullRefs.stream().filter(ref -> ref.range().source().equals(base.id())
                || ref.range().source().equals(root.id()) && ref.range().startOffset() < header.length() + rootModel.length())
                .toList();
        assertEquals(2, expected.size());
        assertEquals(expected, graph.references().stream().filter(ref -> sources.get(ref.range().source()).slice(ref.range()).equals("INTERLIS.NAME")).toList());
        assertEquals(expected, schema.queries().referencesTo(handle));
        for (var ref : expected) {
            assertTrue(graph.symbols().stream().anyMatch(s -> ScopeId.forOwner(s.id()).equals(ref.originalScope())));
            assertEquals("INTERLIS.NAME", sources.get(ref.range().source()).text()
                    .substring(ref.range().startOffset(), ref.range().endOffset()));
        }
        var imported = graph.references().stream().filter(ref -> sources.get(ref.range().source()).slice(ref.range()).equals("Base.D")).findFirst().orElseThrow();
        assertTrue(fullGraph.references().contains(imported));
        assertEquals(List.of("Base", "D"), imported.segments().stream().map(segment -> segment.text()).toList());
        assertTrue(imported.segments().stream().allMatch(segment ->
                segment.target().flatMap(graph::symbol).isPresent()));

        var otherRequest = CompilerTestSupport.request(List.of("Other"), sources, List.of(binding), options);
        var reuse = new AnalysisReuse(Optional.of(success.analysis()), success.analysis().syntaxSnapshots());
        assertInstanceOf(CompilationOutcome.Succeeded.class, engine.compile(otherRequest, reuse, token));
        assertEquals(expected, schema.queries().referencesTo(handle));
    }

    @Test
    void unrelatedBrokenModelStaysOutsideTheCompiledClosure() {
        SourceText base = source("base.ili", BASE);
        SourceText survey = source("survey.ili", SURVEY);
        SourceText broken = source("unrelated.ili", UNRELATED_BROKEN);
        SyntaxSnapshot baseSyntax = CompilerTestSupport.parse(base);
        SyntaxSnapshot surveySyntax = CompilerTestSupport.parse(survey);
        ImportBinding binding = CompilerTestSupport.binding(surveySyntax, "Base", base, baseSyntax);
        Map<SourceId, SourceText> sources = new LinkedHashMap<>();
        sources.put(base.id(), base);
        sources.put(survey.id(), survey);
        sources.put(broken.id(), broken);
        CompilationRequest request = new CompilationRequest(
                List.of(new ModelSelector.ByName("Survey", Optional.empty(),
                        Optional.empty())),
                SourceSet.of(sources, List.of(binding), List.of(),
                        new ResolutionFingerprint("test-resolver/selection")),
                CompilerOptions.defaults());
        CompilationOutcome.Succeeded succeeded = assertInstanceOf(
                CompilationOutcome.Succeeded.class,
                CompilerEngines.create().compile(request, CancellationToken.none()));
        List<String> models = succeeded.schema().models().stream()
                .map(ref -> succeeded.analysis().semanticGraph().symbol(ref.symbol()))
                .flatMap(Optional::stream)
                .map(symbol -> symbol.name().value())
                .toList();
        assertEquals(2, models.size(), models.toString());
        assertTrue(models.stream().anyMatch(name -> name.endsWith("Base")), models.toString());
        assertTrue(models.stream().anyMatch(name -> name.endsWith("Survey")), models.toString());
        assertTrue(models.stream().noneMatch(name -> name.contains("Unrelated")), models.toString());
    }

    private static SourceText source(String name, String text) {
        return new SourceText(new SourceId("memory:/" + name), new SourceRevision(1), text);
    }

    @Test
    void unrelatedSemanticErrorInSameFileDoesNotBlockSelectedModel() {
        SourceText source = source("shared.ili", """
                INTERLIS 2.4;
                MODEL Good AT "x" VERSION "1" =
                  TOPIC T = CLASS C = value: TEXT; END C; END T;
                END Good.
                MODEL Bad AT "x" VERSION "1" =
                  TOPIC T = CLASS C = value: Missing; END C; END T;
                END Bad.
                """);
        var request = CompilerTestSupport.request(List.of("Good"),
                Map.of(source.id(), source), List.of(), CompilerOptions.defaults());
        var succeeded = assertInstanceOf(CompilationOutcome.Succeeded.class,
                CompilerEngines.create().compile(request, CancellationToken.none()));
        assertEquals(1, succeeded.schema().models().size());
        assertTrue(succeeded.analysis().diagnostics().stream()
                .anyMatch(d -> d.severity() == guru.interlis.diagnostics.Severity.ERROR));
        var invalid = CompilerTestSupport.request(List.of("Bad"),
                Map.of(source.id(), source), List.of(), CompilerOptions.defaults());
        assertInstanceOf(CompilationOutcome.Rejected.class,
                CompilerEngines.create().compile(invalid, CancellationToken.none()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void resolvedRootUsesTheEditedLocationInAMultiModelFile(String version) {
        var original = source("shared.ili", """
                INTERLIS %s;
                MODEL Neighbour AT "https://example.org" VERSION "1" =
                  STRUCTURE Holder = value: TEXT; END Holder;
                END Neighbour.
                MODEL Good AT "https://example.org" VERSION "1" = END Good.
                """.formatted(version));
        var token = CancellationToken.none();
        var engine = CompilerEngines.create();
        var all = assertInstanceOf(CompilationOutcome.Succeeded.class, engine.compile(
                new CompilationRequest(List.of(new ModelSelector.BySource(original.id())),
                        SourceSet.of(Map.of(original.id(), original)), CompilerOptions.defaults()), token));
        var originalGraph = all.schema().semanticGraph();
        assertEquals(List.of("Neighbour", "Good"), originalGraph.rootModels().stream()
                .map(id -> originalGraph.symbol(id).orElseThrow().name().value()).toList());
        var originalNames = originalGraph.qualifiedNames();
        assertEquals(List.copyOf(all.analysis().semanticGraph().qualifiedNames().entrySet()),
                List.copyOf(originalNames.entrySet()));
        assertThrows(UnsupportedOperationException.class, originalNames::clear);
        assertThrows(UnsupportedOperationException.class, () -> originalNames.get(QualifiedName.of("Good")).clear());

        var edited = new SourceText(original.id(), new SourceRevision(2), original.text().replace("TEXT", "Missing"));
        var selector = new ModelSelector.ByName("Good", Optional.empty(), Optional.empty());
        var current = goodLocation(edited);
        var reuse = new AnalysisReuse(Optional.of(all.analysis()), all.analysis().syntaxSnapshots());
        var exact = rootRequest(selector, new RootResolution.Resolved(current), edited);
        var outcomes = List.of(engine.compile(exact, token), engine.compile(exact, reuse, token));
        for (var outcome : outcomes) {
            var success = assertInstanceOf(CompilationOutcome.Succeeded.class, outcome);
            var graph = success.schema().semanticGraph();
            assertEquals(graph.rootModels(), graph.models());
            assertEquals(1, graph.models().size());
            var model = graph.symbol(graph.models().getFirst()).orElseThrow();
            assertEquals("Good", model.name().value());
            var names = graph.qualifiedNames();
            assertEquals(success.analysis().semanticGraph().qualifiedNames().entrySet().stream()
                    .filter(entry -> !entry.getKey().segments().getFirst().equals("Neighbour")).toList(),
                    List.copyOf(names.entrySet()));
            assertThrows(UnsupportedOperationException.class, names::clear);
            assertThrows(UnsupportedOperationException.class, () -> names.get(QualifiedName.of("Good")).clear());
            var range = assertInstanceOf(Origin.DeclaredOrigin.class, model.origin()).range();
            assertEquals(edited.id(), range.source());
            assertEquals(edited.revision(), range.revision());
            assertEquals(current.declarationOffset(), range.startOffset());
            assertTrue(success.analysis().diagnostics().stream().anyMatch(diagnostic ->
                    diagnostic.code().value().equals("ILI-SEM-0001") && diagnostic.primaryRange()
                            .filter(r -> r.revision().equals(edited.revision()) && edited.slice(r).equals("Missing"))
                            .isPresent()));
        }
        var staleOffset = new ModelLocation(edited.id(), edited.revision(), "Good", Optional.of("1"),
                goodLocation(original).declarationOffset());
        var staleRevision = new ModelLocation(edited.id(), original.revision(), "Good", Optional.of("1"),
                current.declarationOffset());
        for (var stale : List.of(staleRevision, staleOffset)) {
            var rejected = assertInstanceOf(CompilationOutcome.Rejected.class, engine.compile(
                    rootRequest(selector, new RootResolution.Resolved(stale), edited), reuse, token));
            assertEquals(Set.of(RejectionReason.MISSING_INPUT), rejected.rejection().reasons());
        }
        var oldModel = originalGraph.symbol(originalGraph.rootModels().getLast()).orElseThrow();
        assertEquals(original.revision(), assertInstanceOf(Origin.DeclaredOrigin.class, oldModel.origin()).range().revision());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void qualifiedNamesFollowTheFirstSelectedOccurrence(String version) {
        var source = source("duplicates.ili", """
                INTERLIS %s;
                MODEL Same AT "x" VERSION "1" = END Same.
                MODEL Middle AT "x" VERSION "1" = END Middle.
                MODEL Same AT "x" VERSION "2" = END Same.
                """.formatted(version));
        var request = new CompilationRequest(List.of(new ModelSelector.BySource(source.id())),
                SourceSet.of(Map.of(source.id(), source)), CompilerOptions.defaults());
        var graph = CompilerEngines.create().analyze(request, CancellationToken.none()).semanticGraph();
        var same = QualifiedName.of("Same");
        var middle = QualifiedName.of("Middle");
        var duplicates = graph.qualifiedNames().get(same);
        assertEquals(2, duplicates.size());
        var roots = List.of(graph.qualifiedNames().get(middle).getFirst(), duplicates.getLast());
        var names = graph.subsetForModels(Set.copyOf(roots), roots).qualifiedNames();
        assertEquals(List.of(middle, same, QualifiedName.of("INTERLIS")), List.copyOf(names.keySet()));
        assertEquals(List.of(duplicates.getLast()), names.get(same));
    }

    @Test
    void ambiguousResolvedRootRetainsCandidateOrderAndRejectsAnUnverifiableCandidate() {
        var first = source("a.ili", "INTERLIS 2.4; MODEL Good AT \"https://example.org\" VERSION \"1\" = END Good.");
        var second = source("z.ili", first.text());
        var selector = new ModelSelector.ByName("Good", Optional.empty(), Optional.empty());
        var engine = CompilerEngines.create();
        var token = CancellationToken.none();
        var ambiguous = new RootResolution.Ambiguous(List.of(goodLocation(second), goodLocation(first)));
        var rejected = assertInstanceOf(CompilationOutcome.Rejected.class,
                engine.compile(rootRequest(selector, ambiguous, first, second), token));
        assertTrue(rejected.rejection().reasons().contains(RejectionReason.AMBIGUOUS_INPUT));
        var diagnostic = rejected.analysis().diagnostics().stream()
                .filter(d -> d.code().value().equals("ILI-RES-0002")).findFirst().orElseThrow();
        assertTrue(diagnostic.arguments().contains(new DiagnosticArgument.IdentifierListArgument("candidates",
                List.of(second.id().value(), first.id().value()))));

        var edited = new SourceText(second.id(), new SourceRevision(2), "!! edit\n" + second.text());
        var stale = assertInstanceOf(CompilationOutcome.Rejected.class,
                engine.compile(rootRequest(selector, ambiguous, first, edited), token));
        assertTrue(stale.rejection().reasons().contains(RejectionReason.MISSING_INPUT));
        assertTrue(stale.analysis().diagnostics().stream().anyMatch(d -> d.code().value().equals("ILI-RES-0001")));
    }

    private static ModelLocation goodLocation(SourceText source) {
        return new ModelLocation(source.id(), source.revision(), "Good", Optional.of("1"),
                source.text().indexOf("MODEL Good"));
    }

    private static CompilationRequest rootRequest(ModelSelector.ByName selector, RootResolution resolution,
                                                   SourceText... sources) {
        var byId = new LinkedHashMap<SourceId, SourceText>();
        for (var source : sources) byId.put(source.id(), source);
        return new CompilationRequest(List.of(selector), SourceSet.of(byId, List.of(), List.of(),
                ResolutionFingerprint.none(), List.of(), Map.of(selector, resolution)), CompilerOptions.defaults());
    }
}
