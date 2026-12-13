package guru.interlis.compiler;

import guru.interlis.compiler.query.EditorAssistanceService;
import guru.interlis.diagnostics.DiagnosticArgument;
import guru.interlis.diagnostics.Phase;
import guru.interlis.diagnostics.Severity;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.BindingResolution;
import guru.interlis.model.BooleanType;
import guru.interlis.model.ClassSymbol;
import guru.interlis.model.NameReference;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.RoleSymbol;
import guru.interlis.model.DomainReferenceType;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.ReferenceUsage;
import guru.interlis.model.SymbolId;
import guru.interlis.model.TextType;
import guru.interlis.model.UnresolvedReason;
import guru.interlis.model.query.QueryResult;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.AttributeDeclarationSyntax;
import guru.interlis.syntax.BooleanTypeSyntax;
import guru.interlis.syntax.ParseMode;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.syntax.StructureDeclarationSyntax;
import guru.interlis.syntax.SyntaxServices;
import guru.interlis.syntax.TopicSyntax;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NameVisibilityContractTest {
    private static final CancellationToken TOKEN = CancellationToken.none();

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void incompleteReferenceKeepsTheFollowingBooleanAttributeAcrossEdits(String edition) {
        String validBody = "STRUCTURE S = /* 😀 */ r : REFERENCE TO M.T.A; q : BOOLEAN; END S;";
        var engine = CompilerEngines.create();
        var syntaxService = SyntaxServices.create();
        var assistance = new EditorAssistanceService();
        Optional<AnalysisSnapshot> previous = Optional.empty();
        for (int revision : List.of(7, 8, 9)) {
            boolean valid = revision != 8;
            var source = recoverySource(edition, revision, valid ? validBody : validBody.replace("M.T.A", "M.T."));
            var request = recoveryRequest(source);
            var editorSyntax = syntaxService.parse(source, ParseOptions.defaults(ParseMode.EDITOR), TOKEN);
            var fresh = engine.analyze(request, TOKEN);
            var reused = engine.analyze(request, new AnalysisReuse(previous, Map.of(source.id(), editorSyntax)), TOKEN);
            assertSame(editorSyntax, reused.syntaxSnapshot(source.id()).orElseThrow());
            assertEquals(fresh.diagnostics(), reused.diagnostics());
            var strict = valid ? succeeded(engine.compile(request, TOKEN)).analysis()
                    : rejected(engine.compile(request, TOKEN)).analysis();
            int target = source.text().indexOf("M.T.");
            int semicolon = target + "M.T.".length();
            for (var analysis : List.of(fresh, reused, strict)) {
                var syntax = analysis.syntaxSnapshot(source.id()).orElseThrow();
                assertEquals(valid, syntax.coverage().parseComplete());
                assertEquals(source, syntax.source());
                assertEquals(source.text(), syntax.reconstruct());
                assertTrue(syntax.consumedEntireInput());
                var topic = assertInstanceOf(TopicSyntax.class, syntax.root().models().getFirst().members().getFirst());
                var structure = topic.members().stream().filter(StructureDeclarationSyntax.class::isInstance)
                        .map(StructureDeclarationSyntax.class::cast).findFirst().orElseThrow();
                var attributes = structure.members().stream().filter(AttributeDeclarationSyntax.class::isInstance)
                        .map(AttributeDeclarationSyntax.class::cast).filter(attribute -> attribute.name().equals("q"))
                        .toList();
                assertEquals(1, attributes.size());
                var attribute = attributes.getFirst();
                int declaration = source.text().indexOf("q : BOOLEAN;");
                assertEquals(source.range(declaration, declaration + "q : BOOLEAN;".length()), attribute.range());
                assertInstanceOf(BooleanTypeSyntax.class, attribute.type());
                var symbols = analysis.queries().findQualifiedName(QualifiedName.of("M", "T", "S", "q"));
                assertEquals(1, symbols.size());
                assertInstanceOf(AttributeSymbol.class, analysis.queries().symbol(symbols.getFirst()).known().orElseThrow());
                assertInstanceOf(BooleanType.class, analysis.queries().declaredType(symbols.getFirst()).known().orElseThrow());
                if (valid) {
                    assertBoundTarget(analysis, source, ReferenceUsage.TYPE_USE, target, "M.T.A", "A");
                } else {
                    assertIncompleteTarget(analysis, source, ReferenceUsage.TYPE_USE, target);
                    var error = syntax.diagnostics().stream()
                            .filter(d -> d.primaryRange().orElseThrow().equals(source.range(semicolon, semicolon + 1)))
                            .findFirst().orElseThrow();
                    assertEquals("ILI-SYN-0002", error.code().value());
                    assertEquals(List.of(new DiagnosticArgument.TokenArgument("actual", ";"),
                            new DiagnosticArgument.IdentifierListArgument("expected",
                                    List.of("'INTERLIS'", "'METAOBJECT'", "'SIGN'", "Name"))), error.arguments());
                    assertTrue(assistance.quickFixes(analysis, source.range(0, source.length()), TOKEN).isEmpty());
                }
            }
            previous = Optional.of(reused);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void damagedRoleTargetCannotBindAcrossOr(String edition) {
        assertTargetRecovery(edition, "ASSOCIATION L = a -- M.T. OR B; b -- A; END L;",
                ReferenceUsage.ROLE_TARGET, " OR ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void damagedRestrictionCannotBindAcrossSemicolon(String edition) {
        assertTargetRecovery(edition, "STRUCTURE S = r : REFERENCE TO ANYCLASS RESTRICTION (M.T.; B); END S;",
                ReferenceUsage.TYPE_USE, "; ");
    }

    private static SourceText recoverySource(String edition, long revision, String body) {
        return new SourceText(new SourceId("memory:/reference-recovery.ili"), new SourceRevision(revision), """
                INTERLIS %s;
                MODEL M AT "https://example.org" VERSION "1" =
                  TOPIC T =
                    CLASS A =
                      flag : BOOLEAN;
                    END A;
                    CLASS B = END B;
                    %s
                    CLASS Following = END Following;
                  END T;
                END M.
                """.formatted(edition, body));
    }

    private static CompilationRequest recoveryRequest(SourceText source) {
        return new CompilationRequest(List.of(new ModelSelector.BySource(source.id())),
                SourceSet.of(Map.of(source.id(), source)), CompilerOptions.defaults());
    }

    private static void assertTargetRecovery(String edition, String body, ReferenceUsage usage, String separator) {
        var engine = CompilerEngines.create();
        var damaged = recoverySource(edition, 7, body);
        var rejected = rejected(engine.compile(recoveryRequest(damaged), TOKEN));
        for (var analysis : List.of(rejected.analysis(), engine.analyze(recoveryRequest(damaged), TOKEN))) {
            int start = damaged.text().indexOf("M.T.");
            assertIncompleteTarget(analysis, damaged, usage, start);
            var syntax = analysis.syntaxSnapshot(damaged.id()).orElseThrow();
            assertFalse(syntax.coverage().parseComplete());
            assertTrue(syntax.consumedEntireInput());
            assertEquals(damaged.text(), syntax.reconstruct());
            String delimiter = separator.strip();
            int offset = damaged.text().indexOf(delimiter, start + "M.T.".length());
            assertTrue(syntax.diagnostics().stream().anyMatch(d -> d.phase() == Phase.PARSING
                    && d.severity() == Severity.ERROR
                    && d.primaryRange().orElseThrow().equals(damaged.range(offset, offset + delimiter.length()))));
        }

        var complete = recoverySource(edition, 8, body.replace("M.T." + separator, "M.T.A" + separator));
        var request = recoveryRequest(complete);
        var outcome = succeeded(engine.compile(request, TOKEN));
        for (var analysis : List.of(outcome.analysis(), engine.analyze(request, TOKEN))) {
            var syntax = analysis.syntaxSnapshot(complete.id()).orElseThrow();
            assertTrue(syntax.coverage().parseComplete());
            int start = complete.text().indexOf("M.T.A");
            assertBoundTarget(analysis, complete, usage, start, "M.T.A", "A");
            assertBoundTarget(analysis, complete, usage, start + "M.T.A".length() + separator.length(), "B", "B");
        }
    }

    private static void assertIncompleteTarget(AnalysisSnapshot analysis, SourceText source, ReferenceUsage usage,
                                               int start) {
        var reference = targetAt(analysis, source, usage, start);
        assertEquals(source.range(start, start + 1), reference.range());
        assertInstanceOf(QueryResult.Unresolved.class, analysis.queries().resolveReference(reference.id()));
    }

    private static void assertBoundTarget(AnalysisSnapshot analysis, SourceText source, ReferenceUsage usage,
                                          int start, String spelling, String target) {
        var reference = targetAt(analysis, source, usage, start);
        assertEquals(source.range(start, start + spelling.length()), reference.range());
        var bound = analysis.queries().resolveReference(reference.id()).known().orElseThrow();
        assertEquals(List.of(bound), analysis.queries().findQualifiedName(QualifiedName.of("M", "T", target)));
    }

    private static NameReference targetAt(AnalysisSnapshot analysis, SourceText source, ReferenceUsage usage,
                                          int start) {
        var references = analysis.semanticGraph().references().stream()
                .filter(ref -> ref.usage() == usage && ref.range().source().equals(source.id())
                        && ref.range().startOffset() == start)
                .toList();
        assertEquals(1, references.size(), () -> "Expected a " + usage + " at " + start);
        return references.getFirst();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void movingTheLocalDomainAcrossItsUseRebindsTheAttribute(String edition) {
        var base = source(edition, "Base", "DOMAIN D = TEXT*13;");
        var engine = CompilerEngines.create();
        String use = holder("D");
        String local = "DOMAIN D = TEXT*47;";
        var initialSource = source(edition, "Root", "IMPORTS UNQUALIFIED Base;" + local + use);
        var initial = succeeded(engine.compile(request(initialSource, base), TOKEN));
        assertDomain(initial, initialSource, "D", 47, "Root", "D");

        var movedSource = new SourceText(initialSource.id(), new SourceRevision(2),
                model(edition, "Root", "IMPORTS UNQUALIFIED Base;" + use + local));
        var moved = request(movedSource, base);
        var fresh = succeeded(CompilerEngines.create().compile(moved, TOKEN));
        var reused = succeeded(engine.compile(moved,
                new AnalysisReuse(Optional.of(initial.analysis()), initial.analysis().syntaxSnapshots()), TOKEN));
        assertDomain(fresh, movedSource, "D", 13, "Base", "D");
        assertDomain(reused, movedSource, "D", 13, "Base", "D");
        assertDomain(initial, initialSource, "D", 47, "Root", "D");

        var qualified = source(edition, "Root", "IMPORTS Base;" + use.replace("value: D", "value: Base.D") + local);
        assertDomain(succeeded(engine.compile(request(qualified, base), TOKEN)), qualified, "Base.D", 13, "Base", "D");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void unqualifiedDomainFollowsTheSelectedImportAcrossSameNamedProviders(String edition) {
        var root = source(edition, "Root", "IMPORTS UNQUALIFIED Base;" + holder("D"));
        var first = source(edition, "Base", "DOMAIN D = TEXT*13;");
        var second = CompilerTestSupport.source("memory:/other-base.ili",
                model(edition, "Base", "DOMAIN D = TEXT*47;"));
        var sources = Map.of(root.id(), root, first.id(), first, second.id(), second);
        var consumer = CompilerTestSupport.parse(root);
        var firstBinding = CompilerTestSupport.binding(consumer, "Base", first, CompilerTestSupport.parse(first));
        var secondBinding = CompilerTestSupport.binding(consumer, "Base", second, CompilerTestSupport.parse(second));
        var engine = CompilerEngines.create();
        var initialRequest = CompilerTestSupport.request(List.of("Root"), sources,
                List.of(firstBinding), CompilerOptions.defaults());
        var initial = succeeded(engine.compile(initialRequest, TOKEN));
        assertDomain(initial, root, "D", 13, "Base", "D");

        var changed = CompilerTestSupport.request(List.of("Root"), sources,
                List.of(secondBinding), CompilerOptions.defaults());
        var fresh = succeeded(CompilerEngines.create().compile(changed, TOKEN));
        var reused = succeeded(engine.compile(changed,
                new AnalysisReuse(Optional.of(initial.analysis()), initial.analysis().syntaxSnapshots()), TOKEN));
        for (var outcome : List.of(fresh, reused)) {
            assertDomain(outcome, root, "D", 47, "Base", "D");
            var graph = outcome.schema().semanticGraph();
            var domain = graph.qualifiedNames().get(QualifiedName.of("Base", "D")).getFirst();
            assertEquals(second.id(), graph.symbol(domain).orElseThrow().nameRange().orElseThrow().source());
        }
        assertDomain(initial, root, "D", 13, "Base", "D");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void invisibleAndAmbiguousNamesKeepDistinctUseSiteDiagnostics(String edition) {
        var base = source(edition, "Base", "DOMAIN D = TEXT*13;");
        var other = source(edition, "Other", "DOMAIN D = TEXT*22;");
        var engine = CompilerEngines.create();
        for (String name : List.of("Missing", "D", "Root.D")) {
            var missing = source(edition, "Root", holder(name) + "DOMAIN D = TEXT*47;");
            var failure = rejected(engine.compile(request(missing), TOKEN));
            assertUseDiagnostic(failure, missing, name, "ILI-SEM-0001");
        }
        var ambiguous = source(edition, "Root", "IMPORTS UNQUALIFIED Base, UNQUALIFIED Other;"
                + holder("D") + "DOMAIN D = TEXT*47;");
        var failure = rejected(engine.compile(request(ambiguous, base, other), TOKEN));
        assertUseDiagnostic(failure, ambiguous, "D", "ILI-SEM-0002");
        var graph = failure.analysis().semanticGraph();
        var use = graph.references().stream().filter(ref -> ref.range().source().equals(ambiguous.id()))
                .filter(ref -> ref.usage() == ReferenceUsage.TYPE_USE).findFirst().orElseThrow();
        var binding = assertInstanceOf(BindingResolution.UnresolvedTarget.class, use.resolution());
        assertEquals(UnresolvedReason.AMBIGUOUS_NAME, binding.reason());
        assertEquals(Set.of(graph.qualifiedNames().get(QualifiedName.of("Base", "D")).getFirst(),
                graph.qualifiedNames().get(QualifiedName.of("Other", "D")).getFirst()), Set.copyOf(binding.candidates()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void modelQualificationDoesNotPickAMemberThroughAnImportedTopic(String edition) {
        var left = source(edition, "Left", "TOPIC West = DOMAIN Inner = TEXT*7; END West;");
        var west = source(edition, "West", "DOMAIN Inner = TEXT*19;");
        var engine = CompilerEngines.create();
        for (String imports : List.of("Left", "UNQUALIFIED Left")) {
            var shortName = source(edition, "Root", "IMPORTS " + imports + ";" + holder("West.Inner"));
            assertUseDiagnostic(rejected(engine.compile(request(shortName, left), TOKEN)),
                    shortName, "West.Inner", "ILI-SEM-0001");
        }
        var fullName = source(edition, "Root", "IMPORTS Left;" + holder("Left.West.Inner"));
        assertDomain(succeeded(engine.compile(request(fullName, left), TOKEN)), fullName,
                "Left.West.Inner", 7, "Left", "West", "Inner");
        var modelName = source(edition, "Root", "IMPORTS West, Left;" + holder("West.Inner"));
        assertDomain(succeeded(engine.compile(request(modelName, west, left), TOKEN)), modelName,
                "West.Inner", 19, "West", "Inner");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void basesReferencesAndRolesRequireAlreadyDeclaredTargets(String edition) {
        var engine = CompilerEngines.create();
        String target = "CLASS Target = END Target;";
        String constructions = """
                CLASS Child EXTENDS Target = END Child;
                STRUCTURE Box = ref: REFERENCE TO Target; END Box;
                ASSOCIATION Link = child -- Child; target -- Target; END Link;
                """;
        var early = source(edition, "Root", "TOPIC T = " + target + constructions + "END T;");
        var schema = succeeded(engine.compile(request(early), TOKEN)).schema();
        var graph = schema.semanticGraph();
        var targetId = graph.qualifiedNames().get(QualifiedName.of("Root", "T", "Target")).getFirst();
        var child = assertInstanceOf(ClassSymbol.class, graph.symbol(
                graph.qualifiedNames().get(QualifiedName.of("Root", "T", "Child")).getFirst()).orElseThrow());
        var ref = assertInstanceOf(AttributeSymbol.class, graph.symbol(
                graph.qualifiedNames().get(QualifiedName.of("Root", "T", "Box", "ref")).getFirst()).orElseThrow());
        var role = assertInstanceOf(RoleSymbol.class, graph.symbol(
                graph.qualifiedNames().get(QualifiedName.of("Root", "T", "Link", "target")).getFirst()).orElseThrow());
        assertEquals(Optional.of(targetId), child.baseType());
        assertEquals(Optional.of(targetId), assertInstanceOf(ReferenceType.class,
                graph.type(ref.declaredType()).orElseThrow()).target());
        assertEquals(List.of(targetId), role.targetRoots());

        var late = source(edition, "Root", "TOPIC T = " + constructions + target + "END T;");
        var failure = rejected(engine.compile(request(late), TOKEN));
        var targets = failure.analysis().semanticGraph().references().stream()
                .filter(reference -> late.slice(reference.range()).equals("Target")).toList();
        assertEquals(List.of(ReferenceUsage.BASE_TYPE, ReferenceUsage.TYPE_USE, ReferenceUsage.ROLE_TARGET),
                targets.stream().map(reference -> reference.usage()).toList());
        var invalid = assertInstanceOf(BindingResolution.InvalidTarget.class, targets.getFirst().resolution());
        assertEquals(List.of("ILI-SEM-0004", "ILI-SEM-0001", "ILI-SEM-0001"), targets.stream()
                .map(reference -> failure.analysis().requestDiagnostics().stream()
                        .filter(diagnostic -> diagnostic.primaryRange().orElseThrow().equals(reference.range()))
                        .findFirst().orElseThrow().code().value()).toList());
        assertEquals(List.of(failure.analysis().requestDiagnostics().stream()
                .filter(diagnostic -> diagnostic.code().value().equals("ILI-SEM-0004"))
                .findFirst().orElseThrow().id()), invalid.diagnosticIds());
        for (var usage : targets.subList(1, targets.size())) {
            var binding = assertInstanceOf(BindingResolution.UnresolvedTarget.class, usage.resolution());
            assertEquals(UnresolvedReason.NAME_NOT_FOUND, binding.reason());
        }
    }

    private static String holder(String name) {
        return "TOPIC T = CLASS C = value: " + name + "; END C; END T;";
    }

    private static String model(String edition, String name, String body) {
        return "INTERLIS " + edition + "; MODEL " + name + " AT \"x\" VERSION \"1\" = " + body + " END " + name + ".";
    }

    private static SourceText source(String edition, String name, String body) {
        return CompilerTestSupport.source("memory:/" + name + ".ili", model(edition, name, body));
    }

    private static CompilationRequest request(SourceText root, SourceText... providers) {
        var sources = new LinkedHashMap<guru.interlis.source.SourceId, SourceText>();
        sources.put(root.id(), root);
        var consumer = CompilerTestSupport.parse(root);
        var bindings = java.util.Arrays.stream(providers).map(provider -> {
            sources.put(provider.id(), provider);
            var syntax = CompilerTestSupport.parse(provider);
            return CompilerTestSupport.binding(consumer, syntax.root().models().getFirst().name(), provider, syntax);
        }).toList();
        return CompilerTestSupport.request(List.of("Root"), sources, bindings, CompilerOptions.defaults());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void ordinaryImportsShadowTheOpenPredefinedModelInCompletion(String edition) {
        var base = source(edition, "Base", "DOMAIN UUIDOID = TEXT*13;");
        for (String modifier : List.of("", "UNQUALIFIED ")) {
            var root = source(edition, "Root", "IMPORTS UNQUALIFIED INTERLIS, " + modifier + "Base; "
                    + "TOPIC T = CLASS C = local: UUIDOID; builtin: INTERLIS.UUIDOID; END C; END T;");
            var schema = succeeded(CompilerEngines.create().compile(request(root, base), TOKEN)).schema();
            var queries = schema.queries();
            var owner = queries.findQualifiedName(QualifiedName.of("Root", "T", "C")).getFirst();
            var scope = new guru.interlis.model.ScopeRef(queries.snapshotId(), guru.interlis.model.ScopeId.forOwner(owner.symbol()));
            var selected = queries.findQualifiedName(QualifiedName.of(modifier.isEmpty() ? "INTERLIS" : "Base", "UUIDOID")).getFirst();
            assertEquals(List.of(selected), queries.visibleSymbols(scope, new guru.interlis.model.NamePrefix("UUID")).known().orElseThrow());
        }
    }

    private static CompilationOutcome.Succeeded succeeded(CompilationOutcome outcome) {
        return assertInstanceOf(CompilationOutcome.Succeeded.class, outcome, () ->
                outcome instanceof CompilationOutcome.Rejected rejected
                        ? rejected.analysis().diagnostics().toString() : outcome.toString());
    }

    private static CompilationOutcome.Rejected rejected(CompilationOutcome outcome) {
        var failure = assertInstanceOf(CompilationOutcome.Rejected.class, outcome);
        assertEquals(Set.of(RejectionReason.SOURCE_ERRORS), failure.rejection().reasons());
        return failure;
    }

    private static void assertUseDiagnostic(CompilationOutcome.Rejected failure, SourceText root,
                                            String name, String code) {
        var diagnostic = failure.analysis().requestDiagnostics().stream()
                .filter(d -> d.code().value().equals(code)).findFirst().orElseThrow();
        var range = diagnostic.primaryRange().orElseThrow();
        assertEquals(root.revision(), range.revision());
        assertEquals(root.text().indexOf("value: ") + "value: ".length(), range.startOffset());
        assertEquals(name, root.slice(range));
    }

    private static void assertDomain(CompilationOutcome.Succeeded outcome, SourceText root,
                                     String spelling, int length, String... domainName) {
        var schema = outcome.schema();
        var queries = schema.queries();
        var graph = schema.semanticGraph();
        SymbolId domain = queries.findQualifiedName(QualifiedName.of(domainName)).getFirst().symbol();
        var ref = queries.findQualifiedName(QualifiedName.of("Root", "T", "C", "value")).getFirst();
        var attribute = assertInstanceOf(AttributeSymbol.class, queries.symbol(ref).known().orElseThrow());
        var alias = assertInstanceOf(DomainReferenceType.class, graph.type(attribute.declaredType()).orElseThrow());
        assertEquals(domain, alias.targetDomain());
        var effective = graph.effectiveType(attribute.id()).orElseThrow();
        assertEquals(List.of(domain), effective.aliasPath());
        assertEquals(length, assertInstanceOf(TextType.class, graph.type(effective.effectiveType()).orElseThrow())
                .maxLength().orElseThrow());
        var use = graph.references().stream().filter(r -> r.usage() == ReferenceUsage.TYPE_USE)
                .filter(r -> r.range().source().equals(root.id())).findFirst().orElseThrow();
        assertEquals(domain, assertInstanceOf(BindingResolution.BoundTarget.class, use.resolution()).target());
        assertEquals(root.revision(), use.range().revision());
        assertEquals(spelling, root.slice(use.range()));
    }
}
