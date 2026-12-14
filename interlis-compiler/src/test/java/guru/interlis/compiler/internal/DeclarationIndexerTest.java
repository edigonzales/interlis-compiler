package guru.interlis.compiler.internal;

import guru.interlis.compiler.AnalysisSnapshot;
import guru.interlis.compiler.CompilationRequest;
import guru.interlis.compiler.CompilerEngines;
import guru.interlis.compiler.CompilerOptions;
import guru.interlis.compiler.ModelSelector;
import guru.interlis.compiler.SourceSet;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.Origin;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DeclarationIndexerTest {
    private static final CancellationToken TOKEN = CancellationToken.none();

    @Test
    void repeatedTopicNamesKeepTheirDeclarationRangesAcrossModelsAndReuse() {
        for (String version : List.of("2.3", "2.4")) {
            String text = """
                    INTERLIS %s;
                    MODEL East AT "https://example.org" VERSION "1" =
                      TOPIC Roads = END Roads;
                    END East.
                    !! 🗺 Second road network
                    MODEL West AT "https://example.org" VERSION "1" =
                      TOPIC Roads = END Roads;
                    END West.
                    """.formatted(version).replace("\n", "\r\n");
            var source = new SourceText(new SourceId("memory:/roads.ili"), new SourceRevision(7), text);
            var previous = analyze(Map.of(source.id(), source));
            var syntax = List.of(previous.syntaxSnapshots().get(source.id()));
            var fresh = new DeclarationIndexer().index(syntax, Optional.empty(), TOKEN);
            var reused = new DeclarationIndexer().index(syntax, Optional.of(previous), TOKEN);

            for (String model : List.of("East", "West")) {
                int start = text.indexOf(model);
                int topic = text.indexOf("Roads", start);
                for (var index : List.of(fresh, reused)) {
                    assertEquals(source.range(start, start + model.length()),
                            index.byQualifiedName(model).getFirst().nameRange().orElseThrow());
                    assertEquals(source.range(topic, topic + "Roads".length()),
                            index.byQualifiedName(model + ".Roads").getFirst().nameRange().orElseThrow());
                }
            }
        }
    }

    @Test
    void ambiguousPreviousModelsReserveIdsEvenWithoutReusableAnchors() {
        var source = source("duplicate", """
                MODEL M AT "https://example.org" VERSION "1" =
                  STRUCTURE A = name: TEXT; END A;
                END M.
                MODEL M AT "https://example.org" VERSION "2" =
                  STRUCTURE B = flag: BOOLEAN; END B;
                END M.
                """);
        var previous = analyze(Map.of(source.id(), source));
        var syntax = List.of(previous.syntaxSnapshots().get(source.id()));
        var fresh = new DeclarationIndexer().index(syntax, Optional.empty(), TOKEN);
        var reused = new DeclarationIndexer().index(syntax, Optional.of(previous), TOKEN);

        var reserved = previous.semanticGraph().symbols().stream()
                .filter(symbol -> symbol.origin() instanceof Origin.DeclaredOrigin)
                .map(symbol -> symbol.id()).toList();
        assertEquals(2, fresh.byQualifiedName("M").size());
        assertEquals(Set.copyOf(fresh.all().stream().map(DeclInfo::id).toList()), Set.copyOf(reserved));
        assertEquals(fresh.all().stream().map(DeclInfo::qualifiedName).toList(),
                reused.all().stream().map(DeclInfo::qualifiedName).toList());
        assertTrue(reused.all().stream().noneMatch(declaration -> reserved.contains(declaration.id())));
        assertConsistent(reused);
    }

    @Test
    void freshAndRemappedIndexesPublishTheSameOrderedDeclarationsAcrossSources() {
        var first = source("a", """
                MODEL A AT "https://example.org" VERSION "1" =
                  STRUCTURE Row = name: TEXT; flag: BOOLEAN; END Row;
                END A.
                """);
        var second = source("b", """
                MODEL B AT "https://example.org" VERSION "1" =
                  DOMAIN Label = TEXT;
                END B.
                """);
        var previous = analyze(Map.of(first.id(), first, second.id(), second));
        var syntax = List.of(previous.syntaxSnapshots().get(second.id()), previous.syntaxSnapshots().get(first.id()));
        var fresh = new DeclarationIndexer().index(syntax, Optional.empty(), TOKEN);
        var reused = new DeclarationIndexer().index(syntax, Optional.of(previous), TOKEN);

        assertEquals(List.of("A", "B"), fresh.models().stream().map(ModelDecl::name).toList());
        assertEquals(List.of("A", "A.Row", "A.Row.name", "A.Row.flag", "B", "B.Label"),
                fresh.all().stream().map(DeclInfo::qualifiedName).toList());
        assertIterableEquals(fresh.all(), reused.all());
        assertEquals(fresh.models(), reused.models());
        for (var index : List.of(fresh, reused)) {
            assertConsistent(index);
            var row = index.byQualifiedName("A.Row").getFirst();
            assertEquals(List.of("name", "flag"), index.children(row.id()).stream().map(DeclInfo::name).toList());
            assertThrows(UnsupportedOperationException.class, () -> index.models().clear());
            assertThrows(UnsupportedOperationException.class, () -> index.all().clear());
            assertThrows(UnsupportedOperationException.class, () -> index.qualifiedNames().clear());
            assertThrows(UnsupportedOperationException.class, () -> index.byQualifiedName("A.Row").clear());
            assertThrows(UnsupportedOperationException.class, () -> index.children(row.id()).clear());
        }

        var earlier = analyze(Map.of(first.id(), first));
        var withoutMatches = new DeclarationIndexer().index(List.of(syntax.getFirst()), Optional.of(earlier), TOKEN);
        var secondOnly = new DeclarationIndexer().index(List.of(syntax.getFirst()), Optional.empty(), TOKEN);
        assertIterableEquals(secondOnly.all(), withoutMatches.all());
        assertConsistent(withoutMatches);
    }

    private static SourceText source(String name, String models) {
        return new SourceText(new SourceId("memory:/" + name + ".ili"), new SourceRevision(1),
                "INTERLIS 2.4;\n" + models);
    }

    private static AnalysisSnapshot analyze(Map<SourceId, SourceText> sources) {
        var roots = sources.keySet().stream().sorted(Comparator.comparing(SourceId::value))
                .<ModelSelector>map(ModelSelector.BySource::new).toList();
        return CompilerEngines.create().analyze(
                new CompilationRequest(roots, SourceSet.of(sources), CompilerOptions.defaults()), TOKEN);
    }

    private static void assertConsistent(IndexedDeclarations index) {
        for (var entry : index.models()) {
            assertSame(entry.declaration(), index.byId(entry.id()).orElseThrow());
            assertEquals(entry.sourceId(), entry.syntax().range().source());
            assertEquals(entry.source().revision(), entry.syntax().range().revision());
        }
        int previousOrder = 0;
        for (var declaration : index.all()) {
            assertTrue(declaration.order() > previousOrder);
            previousOrder = declaration.order();
            assertSame(declaration, index.byId(declaration.id()).orElseThrow());
            var names = index.byQualifiedName(declaration.qualifiedName());
            assertSame(declaration, names.stream().filter(candidate -> candidate.id().equals(declaration.id()))
                    .findFirst().orElseThrow());
            if (declaration.owner().isPresent()) {
                var owner = declaration.owner().orElseThrow();
                assertTrue(index.children(owner).stream().anyMatch(child -> child == declaration));
                assertEquals(index.modelOfSymbol(owner), index.modelOfSymbol(declaration.id()));
            } else {
                assertEquals(Optional.of(declaration.id()), index.modelOfSymbol(declaration.id()));
            }
        }
    }
}
