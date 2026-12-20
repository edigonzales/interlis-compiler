package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.source.SourceRevision;
import org.junit.jupiter.api.Test;

import java.util.List;

import static guru.interlis.validation.DatasetRuleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class DatasetUniqueTest {
    @Test
    void checksMetaobjectNamesAcrossConcreteReferenceSystemsIn23() {
        checkMetaobjectNames("2.3", "<Checks.Data BID='data' CONSISTENCY='%s'>%s</Checks.Data>", """
                <Checks.Data.Datum TID='a'><Name>Alpha</Name></Checks.Data.Datum>
                <Checks.Data.Frame TID='b'><Name>Beta</Name></Checks.Data.Frame>
                """);
    }

    @Test
    void checksMetaobjectNamesAcrossConcreteReferenceSystemsIn24() {
        checkMetaobjectNames("2.4", "<Data i:bid='data' i:consistency='%s'>%s</Data>", """
                <Datum i:tid='a'><i:Name>Alpha</i:Name></Datum>
                <Frame i:tid='b'><i:Name>Beta</i:Name></Frame>
                """);
    }

    private static void checkMetaobjectNames(String version, String basket, String objects) {
        var schema = ValidationPlannerTest.compile("""
                INTERLIS %s;
                REFSYSTEM MODEL Checks AT "https://example.org/checks" VERSION "1" =
                  TOPIC Data =
                    CLASS Datum EXTENDS INTERLIS.REFSYSTEM = END Datum;
                    CLASS Frame EXTENDS INTERLIS.REFSYSTEM = END Frame;
                  END Data;
                END Checks.
                """.formatted(version));
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(ValidationPlannerTest.transfer(schema), ValidationProfile.DATASET)).plan();
        var rule = plan.datasetRules().getFirst().key();
        assertTrue(rule.declaration().symbol().value().endsWith(":METAOBJECT.NameUnique"));
        assertTrue(plan.transferPlan().object(rule.applicationRoot()).isEmpty());

        var empty = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("empty", basket.formatted("COMPLETE", "")));
        assertEquals(List.of(new DatasetRuleCoverage(rule, DatasetRuleCoverage.ScopeKind.DATASET,
                DatasetRuleCoverage.Outcome.SATISFIED, 1, 0, 0, 0, 0)), empty.coverage().datasetRules());

        var incomplete = validate(plan, DatasetScope.SUPPLIED_DATASET,
                primary("incomplete", basket.formatted("INCOMPLETE", objects)));
        assertEquals(List.of(new DatasetRuleCoverage(rule, DatasetRuleCoverage.ScopeKind.DATASET,
                DatasetRuleCoverage.Outcome.NO_VIOLATION_IN_AVAILABLE_SCOPE, 1, 2, 2, 0, 0)),
                incomplete.coverage().datasetRules());

        var distinct = primary("distinct", basket.formatted("COMPLETE", objects));
        var duplicate = primary("duplicate", basket.formatted("COMPLETE", objects.replace("Beta", "Alpha")));
        for (var scope : DatasetScope.values()) {
            var result = validate(plan, scope, distinct);
            assertEquals(0, result.detectedViolations());
            var expected = scope == DatasetScope.SUPPLIED_DATASET ? DatasetRuleCoverage.Outcome.SATISFIED
                    : DatasetRuleCoverage.Outcome.NO_VIOLATION_IN_AVAILABLE_SCOPE;
            assertEquals(List.of(new DatasetRuleCoverage(rule, DatasetRuleCoverage.ScopeKind.DATASET,
                    expected, 1, 2, 2, 0, 0)), result.coverage().datasetRules());

            var conflict = validate(plan, scope, duplicate);
            assertEquals(List.of(new DatasetRuleCoverage(rule, DatasetRuleCoverage.ScopeKind.DATASET,
                    DatasetRuleCoverage.Outcome.VIOLATED, 1, 2, 2, 1, 0)), conflict.coverage().datasetRules());
            assertEquals(1, conflict.detectedViolations());
            assertEquals(ValidationCode.DATASET_UNIQUE_DUPLICATE, conflict.examples().getFirst().code());
        }
    }

    @Test
    void detectsDuplicateTerminalReferencesWhenTheTargetIsMissing() {
        var plan = plan("""
                CLASS Peer = END Peer;
                STRUCTURE Link = peer: REFERENCE TO Peer; END Link;
                CLASS Item =
                  link: Link;
                  UNIQUE link->peer;
                END Item;
                """);
        var first = "<Item i:tid='first'><link><Link><peer i:ref='missing'/></Link></link></Item>";
        var second = "<Item i:tid='second'><link><Link><peer i:ref='%s'/></Link></link></Item>";
        for (var target : List.of("missing", "other")) {
            var report = validate(plan, DatasetScope.SUPPLIED_DATASET,
                    primary("p", basket("data", first + second.formatted(target))));
            assertEquals(target.equals("missing") ? 1 : 0, report.examples().stream()
                    .filter(diagnostic -> diagnostic.code() == ValidationCode.DATASET_UNIQUE_DUPLICATE).count(),
                    report.examples().toString());
        }
    }

    @Test
    void groupsInheritedGlobalKeysAcrossSiblingsBasketsAndInputs() {
        var plan = plan("""
                CLASS Base (ABSTRACT) =
                  code: TEXT*20;
                  amount: 0.00..20.00;
                  UNIQUE code, amount;
                  UNIQUE (BASKET) code, amount;
                END Base;
                CLASS Left EXTENDS Base = END Left;
                CLASS Right EXTENDS Base = END Right;
                """);
        var first = "<Left i:tid='first'><code>ab</code><amount>1.0</amount></Left>";
        var second = "<Right i:tid='second'><code>ab</code><amount>1.00</amount></Right>";
        var third = "<Left i:tid='third'><code>ab</code><amount>1.000</amount></Left>";
        var report = validate(plan, DatasetScope.PARTIAL_DATASET,
                primary("main", basket("same", first) + basket("later", second)),
                primary("other", basket("same", third)));
        assertEquals(1, report.detectedViolations());
        var duplicate = report.examples().getFirst();
        assertEquals(ValidationCode.DATASET_UNIQUE_DUPLICATE, duplicate.code());
        assertEquals(List.of("main", "later", "second", "3"), duplicate.arguments());
        assertEquals("first", duplicate.data().tid().orElseThrow().value());
        assertEquals(1, report.coverage().datasetRules().stream().filter(
                rule -> rule.outcome() == DatasetRuleCoverage.Outcome.VIOLATED).count());
        assertEquals(3, report.coverage().datasetRules().stream().filter(
                rule -> rule.scopeKind() == DatasetRuleCoverage.ScopeKind.BASKET).findFirst().orElseThrow().scopes());

        var sameBasket = validate(plan, DatasetScope.PARTIAL_DATASET, primary("main", basket("together", first + second)));
        assertEquals(2, sameBasket.detectedViolations());
    }

    @Test
    void keepsBasketCoverageWhenReturningToEarlierScopesForDuplicates() {
        var plan = plan("CLASS Item = code: TEXT*20; UNIQUE (BASKET) code; END Item;");
        var first = primary("first-file", basket("shared", """
                <Item i:tid='east-first'><code>east</code></Item>
                <Item i:tid='east-second'><code>east</code></Item>
                <Item i:tid='west-first'><code>west</code></Item>
                <Item i:tid='west-second'><code>west</code></Item>
                """) + basket("empty", "") + """
                <Data i:bid='open' i:consistency='INCOMPLETE'>
                  <Item i:tid='open-east'><code>east</code></Item>
                </Data>
                """);
        var second = primary("second-file", basket("shared", """
                <Item i:tid='single-east'><code>east</code></Item>
                <Item i:tid='north-first'><code>north</code></Item>
                <Item i:tid='north-second'><code>north</code></Item>
                """));
        var support = reference("support", basket("shared", """
                <Item i:tid='reference-east-one'><code>east</code></Item>
                <Item i:tid='reference-east-two'><code>east</code></Item>
                """));

        var report = validate(plan, DatasetScope.PARTIAL_DATASET, first, second, support);

        assertEquals(3, report.detectedViolations());
        var examples = report.examples();
        assertEquals(List.of("east-first", "west-first", "north-first"), examples.stream()
                .map(diagnostic -> diagnostic.data().tid().orElseThrow().value()).toList());
        assertTrue(examples.stream().allMatch(diagnostic -> diagnostic.code() == ValidationCode.DATASET_UNIQUE_DUPLICATE
                && diagnostic.data().basket().orElseThrow().value().equals("shared")));
        assertEquals(List.of(List.of("first-file", "shared", "east-second", "2"),
                        List.of("first-file", "shared", "west-second", "2"),
                        List.of("second-file", "shared", "north-second", "2")),
                examples.stream().map(ValidationDiagnostic::arguments).toList());
        assertEquals(List.of("east-second", "west-second", "north-second"), examples.stream()
                .map(diagnostic -> diagnostic.relatedData().orElseThrow().tid().orElseThrow().value()).toList());

        var rule = plan.datasetRules().getFirst().key();
        var kind = DatasetRuleCoverage.ScopeKind.BASKET;
        assertEquals(List.of(
                new DatasetRuleCoverage(rule, kind, DatasetRuleCoverage.Outcome.VIOLATED, 2, 7, 7, 3, 0),
                new DatasetRuleCoverage(rule, kind, DatasetRuleCoverage.Outcome.SATISFIED, 1, 0, 0, 0, 0),
                new DatasetRuleCoverage(rule, kind, DatasetRuleCoverage.Outcome.NO_VIOLATION_IN_AVAILABLE_SCOPE,
                        1, 1, 1, 0, 0),
                new DatasetRuleCoverage(rule, kind, DatasetRuleCoverage.Outcome.NOT_APPLICABLE, 1, 2, 2, 0, 0)),
                report.coverage().datasetRules());
    }

    @Test
    void excludesFalseAndUndefinedWhereAndUndefinedKeysButRetainsExactText() {
        var plan = plan("""
                CLASS Item =
                  active: BOOLEAN;
                  code: TEXT*20;
                  tail: TEXT*20;
                  UNIQUE WHERE active: code, tail;
                END Item;
                """);
        var rows = """
                <Item i:tid='a'><active>true</active><code>é</code><tail>x</tail></Item>
                <Item i:tid='b'><active>true</active><code>é</code><tail>x</tail></Item>
                <Item i:tid='c'><active>false</active><code>é</code><tail>x</tail></Item>
                <Item i:tid='d'><code>é</code><tail>x</tail></Item>
                <Item i:tid='e'><active>true</active><code>é</code></Item>
                <Item i:tid='f'><active>true</active><code>é</code></Item>
                """;
        var report = validate(plan, DatasetScope.PARTIAL_DATASET, primary("p", basket("basket", rows)));
        assertEquals(0, report.detectedViolations(), report.examples().toString());
        var scope = report.coverage().datasetRules().getFirst();
        assertEquals(DatasetRuleCoverage.Outcome.NO_VIOLATION_IN_AVAILABLE_SCOPE, scope.outcome());
        assertEquals(6, scope.evaluations());
        assertEquals(0, scope.undecidedCandidates());
    }

    @Test
    void referenceInputsSupplyWitnessesWithoutPromotingReferenceOnlyConflicts() {
        var plan = plan("CLASS Item = code: TEXT*20; UNIQUE code; END Item;");
        var report = validate(plan, DatasetScope.PARTIAL_DATASET,
                reference("ref", basket("refBasket", """
                        <Item i:tid='ref1'><code>x</code></Item>
                        <Item i:tid='ref2'><code>x</code></Item>
                        <Item i:tid='ref3'><code>y</code></Item>
                        <Item i:tid='ref4'><code>y</code></Item>
                        """)),
                primary("primary", basket("primaryBasket", "<Item i:tid='subject'><code>x</code></Item>")));
        assertEquals(1, report.detectedViolations());
        assertEquals("subject", report.examples().getFirst().data().tid().orElseThrow().value());
        assertEquals(List.of("ref", "refBasket", "ref1", "3"), report.examples().getFirst().arguments());
    }

    @Test
    void retainsRuleOrderedExamplesWhenSeveralUniqueRulesFindDuplicates() {
        var plan = plan("""
                CLASS Catalogue = entry: TEXT*20; END Catalogue;
                CLASS Item =
                  code: TEXT*20;
                  catalogue: TEXT*20;
                  amount: 0.00..10.00;
                  active: BOOLEAN;
                  UNIQUE GlobalCode: code;
                  EXISTENCE CONSTRAINT catalogue REQUIRED IN Catalogue:entry;
                  UNIQUE (BASKET) BasketAmount: WHERE active: amount;
                END Item;
                CLASS Survey EXTENDS Item = END Survey;
                """);
        var support = reference("support", basket("reference", """
                <Item i:tid='match'><code>match</code></Item>
                <Catalogue i:tid='known'><entry>known</entry></Catalogue>
                """));
        var subject = primary("subject", basket("delivery", """
                <Item i:tid='early'><catalogue>missing</catalogue><amount>7.0</amount><active>true</active></Item>
                <Survey i:tid='matched'><code>match</code><catalogue>known</catalogue><amount>7.00</amount><active>true</active></Survey>
                <Survey i:tid='filtered'><code>solo</code><catalogue>known</catalogue><amount>7.000</amount><active>false</active></Survey>
                """));
        var rules = plan.datasetRules().stream().map(DatasetRulePlan::key).toList();
        var token = CancellationToken.none();
        for (var scope : DatasetScope.values()) {
            var options = new DatasetOptions(new ValidationOptions(2, true), scope);
            ValidationReport report;
            try (var storage = new InMemoryValidationStorage();
                 var run = DatasetValidator.session(plan, options, storage);
                 var referenceReader = reader(plan, support.baskets());
                 var primaryReader = reader(plan, subject.baskets())) {
                run.readInput(support.descriptor(), referenceReader, token);
                run.readInput(subject.descriptor(), primaryReader, token);
                report = run.finish(token);
            }

            boolean supplied = scope == DatasetScope.SUPPLIED_DATASET;
            assertEquals(3, report.inspectedObjects());
            assertEquals(supplied ? 3 : 2, report.detectedViolations());
            assertEquals(List.of(ValidationCode.DATASET_UNIQUE_DUPLICATE,
                            supplied ? ValidationCode.EXISTENCE_TARGET_MISSING : ValidationCode.DATASET_UNIQUE_DUPLICATE),
                    report.examples().stream().map(ValidationDiagnostic::code).toList());
            assertEquals(List.of(rules.get(0).declaration(), rules.get(supplied ? 1 : 2).declaration()),
                    report.examples().stream().map(example -> example.rule().declaration()).toList());
            assertEquals(List.of("matched", "early"), report.examples().stream()
                    .map(example -> example.data().tid().orElseThrow().value()).toList());
            assertEquals(List.of("support", "reference", "match", "2"), report.examples().getFirst().arguments());
            if (!supplied) {
                assertEquals(List.of("subject", "delivery", "matched", "2"), report.examples().getLast().arguments());
            }

            var coverage = report.coverage().datasetRules();
            var dataset = DatasetRuleCoverage.ScopeKind.DATASET;
            var basket = DatasetRuleCoverage.ScopeKind.BASKET;
            var violated = DatasetRuleCoverage.Outcome.VIOLATED;
            assertEquals(List.of(new DatasetRuleCoverage(rules.get(0), dataset, violated, 1, 4, 4, 1, 0),
                            supplied ? new DatasetRuleCoverage(rules.get(1), dataset, violated, 1, 3, 3, 1, 0)
                                    : new DatasetRuleCoverage(rules.get(1), dataset,
                                            DatasetRuleCoverage.Outcome.UNDETERMINED, 1, 3, 2, 0, 1),
                            new DatasetRuleCoverage(rules.get(2), basket,
                                    DatasetRuleCoverage.Outcome.NOT_APPLICABLE, 1, 1, 1, 0, 0),
                            new DatasetRuleCoverage(rules.get(2), basket, violated, 1, 3, 3, 1, 0)),
                    coverage);
        }
    }

    @Test
    void standardFunctionWhereParticipatesInDuplicateDetection() {
        var plan = plan("""
                CLASS Item =
                  active: BOOLEAN;
                  code: TEXT*20;
                  UNIQUE WHERE INTERLIS.isOfClass(THIS, >Item): code;
                END Item;
                """);
        var report = validate(plan, DatasetScope.PARTIAL_DATASET, primary("p", basket("data",
                "<Item i:tid='i1'><code>x</code></Item><Item i:tid='i2'><code>x</code></Item>")));
        assertEquals(1, report.detectedViolations());
        var coverage = report.coverage().datasetRules().getFirst();
        assertEquals(DatasetRuleCoverage.Outcome.VIOLATED, coverage.outcome());
        assertEquals(0, coverage.undecidedCandidates());
    }
    @Test
    void evaluatesAnEmptyBasketWithAReferenceWhere() {
        var plan = plan("""
                CLASS Peer = active: BOOLEAN; END Peer;
                STRUCTURE Link = peer: REFERENCE TO Peer; END Link;
                CLASS Item =
                  link: Link;
                  code: TEXT*20;
                  UNIQUE (BASKET) WHERE link->peer->active: code;
                END Item;
                """);
        var report = validate(plan, DatasetScope.PARTIAL_DATASET, primary("p", basket("empty", "")));
        assertEquals(0, report.detectedViolations());
        var coverage = report.coverage().datasetRules().getFirst();
        assertEquals(DatasetRuleCoverage.Outcome.SATISFIED, coverage.outcome());
        assertEquals(1, coverage.scopes());
        assertEquals(0, coverage.candidates());
        assertEquals(0, coverage.evaluations());
    }

    @Test
    void unusedDatasetRulesKeepTheirCoverageWithoutReplayingUnrelatedObjects() {
        var plan = plan("""
                CLASS Other = END Other;
                CLASS Target = amount: 0..100; END Target;
                STRUCTURE Pointer = target: REFERENCE TO Target; END Pointer;
                CLASS Item =
                  code: TEXT*20;
                  pointer: Pointer;
                  UNIQUE code;
                  MANDATORY CONSTRAINT pointer->target->amount == 5;
                END Item;
                """);
        var rows = new StringBuilder();
        for (int i = 0; i < 256; i++) {
            rows.append("<Other i:tid='other").append(i).append("'/>");
        }
        var options = new DatasetOptions(ValidationOptions.defaults(), DatasetScope.PARTIAL_DATASET);
        var token = CancellationToken.none();
        try (var storage = new InMemoryValidationStorage();
             var session = DatasetValidator.session(plan, options, storage);
             var reader = reader(plan, basket("data", rows.toString()))) {
            session.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), reader, token);
            var report = session.finish(token);
            assertEquals(256, report.inspectedObjects());
            assertEquals(0, report.detectedViolations());
            var coverage = report.coverage().datasetRules().getFirst();
            assertEquals(DatasetRuleCoverage.Outcome.NO_VIOLATION_IN_AVAILABLE_SCOPE, coverage.outcome());
            assertEquals(1, coverage.scopes());
            assertEquals(0, coverage.candidates());
            assertEquals(0, coverage.evaluations());
        }
    }

    @Test
    void translatesEnumeratedKeyLabelsToTheOriginalDomain() {
        var schema = ValidationPlannerTest.compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Data =
                    DOMAIN Choices = (first, second);
                    CLASS Item = choice: Choices; UNIQUE choice; END Item;
                  END Data;
                END Checks.
                MODEL German (de) AT "https://example.org/checks" VERSION "1" TRANSLATION OF Checks["1"] =
                  TOPIC Daten =
                    DOMAIN Auswahl = (erst, zweit);
                    CLASS Objekt = wahl: Auswahl; UNIQUE wahl; END Objekt;
                  END Daten;
                END German.
                """, new SourceRevision(1), "Checks", "German");
        var transfer = ValidationPlannerTest.transfer(schema);
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer, ValidationProfile.DATASET)).plan();
        var token = CancellationToken.none();
        try (var store = new InMemoryValidationStorage();
             var run = DatasetValidator.session(plan, DatasetOptions.defaults(), store);
             var original = translatedReader(plan, "Checks", "Item", "original", "first");
             var translated = translatedReader(plan, "German", "Objekt", "translated", "erst")) {
            run.readInput(new InputDescriptor(new InputId("one"), InputRole.PRIMARY), original, token);
            run.readInput(new InputDescriptor(new InputId("two"), InputRole.PRIMARY), translated, token);
            var result = run.finish(token);
            assertEquals(1, result.detectedViolations(), result.coverage().toString());
            assertEquals(ValidationCode.DATASET_UNIQUE_DUPLICATE, result.examples().getFirst().code());
            assertEquals(List.of("two", "basket", "translated", "2"), result.examples().getFirst().arguments());
        }
    }

}
