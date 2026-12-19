package guru.interlis.validation;

import guru.interlis.execution.CancellationReason;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.model.CollectionKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferIdentity;
import guru.interlis.transfer.TransferValue;
import guru.interlis.xtf23.Xtf23Reader;
import guru.interlis.xtf24.Xtf24Reader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static guru.interlis.validation.DatasetRuleTestSupport.neutralReader;
import static guru.interlis.validation.DatasetRuleTestSupport.type;

import static guru.interlis.validation.ValidationCode.*;
import static guru.interlis.validation.ValidationPlannerTest.*;
import static org.junit.jupiter.api.Assertions.*;

class ReferenceResolutionTest {
    private static final String SOURCE =
            "<Item i:tid=\"item\"><pointer><Pointer><link i:ref=\"target\"/></Pointer></pointer></Item>";
    private static final String TARGET = "<Target i:tid=\"target\"/>";

    @Test
    void resolvesLaterTargetsAndSeparatesTypeAndBasketFailures() {
        var forward = validate(false, basket("one", SOURCE + TARGET));
        var backward = validate(false, basket("one", TARGET + SOURCE));
        assertEquals(forward, backward);
        assertTrue(forward.examples().isEmpty());
        assertEquals(1, forward.coverage().checked().stream()
                .filter(c -> c.family() == ValidationCoverage.RuleFamily.REFERENTIAL_INTEGRITY)
                .mapToLong(ValidationCoverage.RuleCount::occurrences).sum());

        assertEquals(List.of(REFERENCE_TARGET_TYPE), codes(validate(false,
                basket("one", SOURCE + "<Other i:tid=\"target\"/>"))));
        assertEquals(List.of(REFERENCE_TARGET_BASKET), codes(validate(false,
                basket("one", SOURCE) + basket("two", TARGET))));
        assertEquals(List.of(REFERENCE_TARGET_MISSING), codes(validate(false, basket("one", SOURCE))));
    }

    @Test
    void keepsAnExternalMissingTargetUndetermined() {
        var report = validate(true, basket("one", SOURCE));
        assertTrue(report.examples().isEmpty());
        assertEquals(1, report.coverage().missingRuntimeContext().stream()
                .filter(c -> c.family() == ValidationCoverage.RuleFamily.REFERENTIAL_INTEGRITY)
                .mapToLong(ValidationCoverage.RuleCount::occurrences).sum());
        assertTrue(validate(true, basket("one", SOURCE) + basket("two", TARGET)).examples().isEmpty());
        assertEquals(List.of(REFERENCE_TARGET_MISSING), codes(validate(true, basket("one", SOURCE), true)));
    }

    @Test
    void resolvesStableIdentitiesAcrossInputsAndReportsAmbiguity() {
        var schema = compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Data =
                    CLASS Target = OID AS INTERLIS.UUIDOID; END Target;
                    STRUCTURE Pointer = link : REFERENCE TO (EXTERNAL) Target; END Pointer;
                    CLASS Item = pointer : Pointer; END Item;
                  END Data;
                END Checks.
                """);
        var transfer = transfer(schema);
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer, ValidationProfile.DATASET)).plan();
        var oid = "71c7dbf0-3dbc-4b5c-aa11-888cbfb13676";
        var source = basket("subject", SOURCE.replace("target", oid));
        var target = basket("reference", TARGET.replace("target", oid));
        for (boolean collision : List.of(false, true)) {
            try (var store = new InMemoryValidationStorage();
                 var session = DatasetValidator.session(plan, DatasetOptions.defaults(), store);
                 var primary = reader(transfer, source);
                 var reference = reader(transfer, target);
                 var duplicate = reader(transfer, target)) {
                var token = CancellationToken.none();
                session.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), primary, token);
                session.readInput(new InputDescriptor(new InputId("reference"), InputRole.REFERENCE), reference, token);
                if (collision) {
                    session.readInput(new InputDescriptor(new InputId("duplicate"), InputRole.REFERENCE), duplicate, token);
                }
                var report = session.finish(token);
                if (collision) {
                    assertEquals(List.of(AMBIGUOUS_OBJECT_IDENTITY, AMBIGUOUS_OBJECT_IDENTITY), codes(report));
                    assertEquals(List.of("reference", "reference", "duplicate", "reference"),
                            report.examples().getFirst().arguments());
                } else {
                    assertTrue(report.examples().isEmpty());
                    assertTrue(report.coverage().missingRuntimeContext().isEmpty());
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
            "CatalogBasket, p:cat, p:cat, id:target, Target, false, ''",
            "CatalogBasket, p:cat, q:cat, id:target, Target, false, ''",
            "MainBasket, p:cat, p:cat, id:target, Target, false, REFERENCE_TARGET_BASKET",
            "CatalogBasket, p:cat, p:other, id:target, Target, false, REFERENCE_TARGET_BASKET",
            "CatalogBasket, p:cat, q:cat, id:missing, Target, false, REFERENCE_TARGET_MISSING",
            "CatalogBasket, p:cat, q:cat, id:target, Other, false, REFERENCE_TARGET_TYPE",
            "CatalogBasket, cat, cat, id:target, Target, false, ''",
            "CatalogBasket, , cat, target, Target, true, REFERENCE_TARGET_BASKET",
            "CatalogBasket, cat, cat, target, Target, true, ''",
            "CatalogBasket, cat, cat, target, Target, false, REFERENCE_TARGET_MISSING"
    })
    void resolvesXtf23BasketIdsInTheirInputContext(String requestedDomain, String requestedBasket,
                                                    String actualBasket, String objectReference, String targetType,
                                                    boolean sameInput, String expectedCode) {
        var schema = compile("""
                INTERLIS 2.3;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  DOMAIN
                    Id = OID TEXT*20;
                    CatalogBasket = OID TEXT*20;
                    MainBasket = OID TEXT*20;
                  TOPIC Catalog =
                    BASKET OID AS CatalogBasket;
                    CLASS Target = OID AS Id; END Target;
                    CLASS Other = OID AS Id; END Other;
                  END Catalog;
                  TOPIC Data =
                    BASKET OID AS MainBasket;
                    DEPENDS ON Catalog;
                    STRUCTURE Pointer = peer: REFERENCE TO (EXTERNAL) Catalog.Target; END Pointer;
                    CLASS Item = link: Pointer; END Item;
                  END Data;
                END Checks.
                """);
        var transfer = transfer(schema);
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer, ValidationProfile.DATASET)).plan();
        var source = """
                <Checks.Data BID="main:primary"><Checks.Data.Item TID="item"><link><Checks.Data.Pointer>
                  <peer REF="%s"%s/>
                </Checks.Data.Pointer></link></Checks.Data.Item></Checks.Data>
                """.formatted(objectReference, requestedBasket == null ? "" : " BID=\"" + requestedBasket + "\"");
        var target = """
                <Checks.Catalog BID="%1$s"><Checks.Catalog.%2$s TID="%3$s"/></Checks.Catalog>
                """.formatted(actualBasket, targetType, objectReference.contains(":") ? "oid:target" : "target");
        var originSpaces = """
                <OIDSPACE NAME="id" OIDDOMAIN="Checks.Id"/>
                <OIDSPACE NAME="oid" OIDDOMAIN="Checks.Id"/>
                <OIDSPACE NAME="main" OIDDOMAIN="Checks.MainBasket"/>
                <OIDSPACE NAME="p" OIDDOMAIN="Checks.%s"/>
                """.formatted(requestedDomain);
        var targetSpaces = """
                <OIDSPACE NAME="oid" OIDDOMAIN="Checks.Id"/>
                <OIDSPACE NAME="p" OIDDOMAIN="Checks.CatalogBasket"/>
                <OIDSPACE NAME="q" OIDDOMAIN="Checks.CatalogBasket"/>
                """;
        var token = CancellationToken.none();
        try (var store = new InMemoryValidationStorage();
             var session = DatasetValidator.session(plan, DatasetOptions.defaults(), store);
             var primary = xtf23(transfer, originSpaces, sameInput ? source + target : source);
             var reference = xtf23(transfer, targetSpaces, target)) {
            session.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), primary, token);
            assertTrue(primary.readNext(token).isEmpty());
            if (!sameInput) {
                session.readInput(new InputDescriptor(new InputId("reference"), InputRole.REFERENCE), reference, token);
                assertTrue(reference.readNext(token).isEmpty());
            }
            var targetHeader = DatasetRuleTestSupport.objectStore(plan, store).getHeader(new ObjectHandle(2));
            assertFalse(targetHeader.hasPayload());
            var report = session.finish(token);
            assertEquals(expectedCode.isEmpty() ? List.of() : List.of(ValidationCode.valueOf(expectedCode)), codes(report));
            assertEquals(sameInput ? 2 : 1, report.inspectedObjects());
            assertTrue(report.coverage().missingRuntimeContext().isEmpty());
            if (!expectedCode.isEmpty()) {
                var diagnostic = report.examples().getFirst();
                if (diagnostic.code() == REFERENCE_TARGET_BASKET) {
                    if (requestedBasket == null) {
                        assertEquals(List.of("2", "MISSING_TARGET_BID"), diagnostic.arguments());
                        assertEquals("A cross-basket reference in INTERLIS 2.3 requires the target basket identifier (BID).",
                                diagnostic.message());
                    } else {
                        assertEquals(List.of("2"), diagnostic.arguments());
                        assertEquals("The referenced object is outside the allowed basket.", diagnostic.message());
                    }
                }
                var data = diagnostic.data();
                assertEquals("main:primary", data.basket().orElseThrow().value());
                assertEquals("item", data.tid().orElseThrow().value());
                var itemSlot = slot(plan, type(plan, "Item"), 0);
                var peerSlot = slot(plan, type(plan, "Pointer"), 0);
                assertEquals(List.of(new DataLocation.Slot(itemSlot), new DataLocation.Slot(peerSlot)), data.path());
            }
        }
    }

    private static Xtf23Reader xtf23(guru.interlis.transfer.TransferPlan plan, String oidSpaces, String data) {
        var xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3">
                  <HEADERSECTION VERSION="2.3" SENDER="test">
                    <MODELS><MODEL NAME="Checks" VERSION="1" URI="https://example.org/checks"/></MODELS>
                    <OIDSPACES>%s</OIDSPACES>
                  </HEADERSECTION>
                  <DATASECTION>%s</DATASECTION>
                </TRANSFER>
                """.formatted(oidSpaces, data);
        return new Xtf23Reader(plan, new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @ParameterizedTest
    @ValueSource(ints = {32, 1800})
    void completesDeepNeutralReferencesWithTheIndependentRangeViolation(int depth) {
        var plan = deepReferencePlan();
        var item = type(plan, "Item");
        var node = type(plan, "Node");
        var tree = slot(plan, item, 0);
        var number = slot(plan, item, 1);
        var children = slot(plan, node, 1);
        var peer = slot(plan, node, 0);
        var token = CancellationToken.none();
        try (var storage = new InMemoryValidationStorage();
             var run = DatasetValidator.session(plan, DatasetOptions.defaults(), storage);
             var reader = neutralReader(plan, "deep", deepItem(plan, depth))) {
            run.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), reader, token);
            assertTrue(reader.readNext(token).isEmpty());
            assertEquals(1, run.findings().detectedViolations());

            var report = run.finish(token);
            assertEquals(ValidationReport.Result.FAILED_CHECKED_SCOPE, report.result());
            assertEquals(Optional.of(DatasetScope.SUPPLIED_DATASET), report.datasetScope());
            assertEquals(1, report.inspectedBaskets());
            assertEquals(1, report.inspectedObjects());
            assertEquals(2, report.detectedViolations());
            assertEquals(List.of(VALUE_OUT_OF_RANGE, REFERENCE_TARGET_MISSING), codes(report));
            assertEquals(List.of(new DataLocation.Slot(number)), report.examples().getFirst().data().path());

            var referencePath = new ArrayList<DataLocation.Step>();
            referencePath.add(new DataLocation.Slot(tree));
            for (int i = 0; i < depth; i++) {
                referencePath.add(new DataLocation.Slot(children));
                referencePath.add(new DataLocation.Index(1));
            }
            referencePath.add(new DataLocation.Slot(peer));
            assertEquals(referencePath, report.examples().getLast().data().path());
            for (var diagnostic : report.examples()) {
                assertEquals("deep", diagnostic.data().basket().orElseThrow().value());
                assertEquals("row1", diagnostic.data().tid().orElseThrow().value());
                assertEquals(Optional.of(item), diagnostic.data().objectType());
            }
            var references = report.coverage().checked().stream()
                    .filter(count -> count.family() == ValidationCoverage.RuleFamily.REFERENTIAL_INTEGRITY)
                    .toList();
            assertEquals(1, references.size());
            assertEquals(peer, references.getFirst().slot());
            assertEquals(1, references.getFirst().occurrences());
            assertTrue(report.coverage().missingRuntimeContext().isEmpty());
        }
    }

    @Test
    void visitsNestedReferencesBeforeTheirSiblings() {
        var plan = DatasetRuleTestSupport.plan("""
                CLASS Target = END Target;
                STRUCTURE Node =
                  peer: REFERENCE TO Target;
                  children: LIST {0..1} OF Node;
                END Node;
                CLASS Item = nodes: LIST {0..*} OF Node; after: REFERENCE TO Target; END Item;
                """);
        var report = DatasetRuleTestSupport.validate(plan, DatasetScope.SUPPLIED_DATASET,
                DatasetRuleTestSupport.primary("primary", basket("tree", """
                        <Item i:tid="item">
                          <nodes><Node><children><Node><peer i:ref="first"/></Node></children></Node></nodes>
                          <nodes><Node><peer i:ref="second"/></Node></nodes>
                          <after i:ref="third"/>
                        </Item>
                        """)));
        var item = type(plan, "Item");
        var node = type(plan, "Node");
        var nodes = new DataLocation.Slot(slot(plan, item, 0));
        var peer = new DataLocation.Slot(slot(plan, node, 0));
        var children = new DataLocation.Slot(slot(plan, node, 1));
        var first = new DataLocation.Index(1);
        assertEquals(List.of(REFERENCE_TARGET_MISSING, REFERENCE_TARGET_MISSING, REFERENCE_TARGET_MISSING),
                codes(report));
        assertEquals(List.of(List.of(nodes, first, children, first, peer),
                        List.of(nodes, new DataLocation.Index(2), peer),
                        List.of(new DataLocation.Slot(slot(plan, item, 1)))),
                report.examples().stream().map(example -> example.data().path()).toList());
    }

    @Test
    void cancellationDuringDeepReferenceTraversalIsTerminal() {
        var plan = deepReferencePlan();
        var token = CancellationToken.none();
        try (var storage = new InMemoryValidationStorage();
             var run = DatasetValidator.session(plan, DatasetOptions.defaults(), storage);
             var reader = neutralReader(plan, "deep", deepItem(plan, 32))) {
            run.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), reader, token);
            var visits = new AtomicInteger();
            var stack = StackWalker.getInstance();
            var traversal = DatasetReferences.class.getName() + "$Traversal";
            CancellationToken cancelDuringTraversal = () -> stack.walk(frames -> frames.anyMatch(frame ->
                    frame.getClassName().equals(traversal) && frame.getMethodName().equals("value")))
                    && visits.incrementAndGet() == 12;
            var cancelled = assertThrows(OperationCancelledException.class, () -> run.finish(cancelDuringTraversal));
            assertEquals(CancellationReason.USER_REQUESTED, cancelled.reason());
            assertEquals(12, visits.get());
            assertEquals(List.of(VALUE_OUT_OF_RANGE), run.findings().examples().stream()
                    .map(ValidationDiagnostic::code).toList());
            assertThrows(ValidationStreamException.class, () -> run.finish(token));
        }
    }

    private static ValidationPlan deepReferencePlan() {
        return DatasetRuleTestSupport.plan("""
                CLASS Target = END Target;
                STRUCTURE Node =
                  peer: REFERENCE TO Target;
                  children: LIST {0..1} OF Node;
                END Node;
                CLASS Item = tree: Node; n: 0..1; END Item;
                """);
    }

    private static TransferValue.Structured deepItem(ValidationPlan plan, int depth) {
        var node = type(plan, "Node");
        var peer = slot(plan, node, 0);
        var children = slot(plan, node, 1);
        var missing = new TransferValue.Reference(
                new TransferIdentity.TransferId("missing", TransferIdentity.IdOrigin.SOURCE),
                Optional.empty(), false, Optional.empty());
        var tree = new TransferValue.Structured(node, Map.of(peer, missing));
        for (int i = 0; i < depth; i++) {
            tree = new TransferValue.Structured(node, Map.of(children,
                    new TransferValue.Repeated(CollectionKind.LIST, List.of(tree))));
        }
        var item = type(plan, "Item");
        return new TransferValue.Structured(item, Map.of(slot(plan, item, 0), tree,
                slot(plan, item, 1), new TransferValue.NumberValue("9", BigDecimal.valueOf(9))));
    }

    private static SymbolRef slot(ValidationPlan plan, SymbolRef type, int index) {
        return plan.object(type).fields().get(index).slot().symbol();
    }

    private static ValidationReport validate(boolean external, String data) {
        return validate(external, data, false);
    }

    private static ValidationReport validate(boolean external, String data, boolean closed) {
        var schema = compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Data =
                    CLASS Target = END Target;
                    CLASS Other = END Other;
                    STRUCTURE Pointer = link : REFERENCE TO %sTarget; END Pointer;
                    CLASS Item = pointer : Pointer; END Item;
                  END Data;
                END Checks.
                """.formatted(external ? "(EXTERNAL) " : ""));
        var transfer = transfer(schema);
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer, ValidationProfile.DATASET)).plan();
        var input = new InputId("primary");
        var options = new DatasetOptions(ValidationOptions.defaults(), closed ? DatasetScope.SUPPLIED_DATASET : DatasetScope.PARTIAL_DATASET);
        try (var store = new InMemoryValidationStorage();
             var session = DatasetValidator.session(plan, options, store);
             var reader = reader(transfer, data)) {
            session.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), reader, CancellationToken.none());
            return session.finish(CancellationToken.none());
        }
    }

    private static Xtf24Reader reader(guru.interlis.transfer.TransferPlan transfer, String data) {
        var xml = """
                <i:transfer xmlns:i="http://www.interlis.ch/xtf/2.4/INTERLIS"
                            xmlns="http://www.interlis.ch/xtf/2.4/Checks">
                  <i:headersection><i:models><i:model>Checks</i:model></i:models><i:sender>test</i:sender></i:headersection>
                  <i:datasection>%s</i:datasection>
                </i:transfer>
                """.formatted(data);
        return new Xtf24Reader(transfer, new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String basket(String bid, String contents) {
        return "<Data i:bid=\"" + bid + "\">" + contents + "</Data>";
    }

    private static List<ValidationCode> codes(ValidationReport report) {
        return report.examples().stream().map(ValidationDiagnostic::code).toList();
    }
}
