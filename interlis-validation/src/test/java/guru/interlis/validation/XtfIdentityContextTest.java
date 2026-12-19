package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.QualifiedName;
import guru.interlis.transfer.TransferEvent.ObjectEvent;
import guru.interlis.transfer.TransferEvent.StartBasket;
import guru.interlis.transfer.TransferIdentity.IdOrigin;
import guru.interlis.transfer.TransferIdentity.ObjectOid;
import guru.interlis.transfer.TransferIdentity.TransferId;
import guru.interlis.transfer.TransferValue.Reference;
import guru.interlis.transfer.TransferValue.Structured;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static guru.interlis.validation.DatasetRuleTestSupport.*;
import static guru.interlis.validation.ValidationPlannerTest.compile;
import static guru.interlis.validation.ValidationPlannerTest.transfer;
import static org.junit.jupiter.api.Assertions.*;

class XtfIdentityContextTest {
    private static final CancellationToken RUN = CancellationToken.none();
    private static final String UUID = "a9b02ef8-8761-4aa8-8843-1f2b7daaf423";

    @Test
    void distinguishesUppercaseStableUuidsFromMalformedIdentifiers() {
        var schema = compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Data =
                    OID AS INTERLIS.UUIDOID;
                    CLASS Item = END Item;
                  END Data;
                END Checks.
                """);
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer(schema), ValidationProfile.DATASET)).plan();
        var data = """
                <Item i:tid="%s"/>
                <Item i:tid="6A3C48B3-4060-4B42-8629-FB150D8BBDBF"/>
                <Item i:tid="6A3C48B3-4060-4B42-8629-FB150D8BBDBG"/>
                """.formatted(UUID);
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("input", basket("first", data)));
        var findings = report.examples();
        assertEquals(List.of(ValidationCode.INVALID_OID, ValidationCode.INVALID_OID),
                findings.stream().map(ValidationDiagnostic::code).toList());
        assertEquals(List.of("UUID_UPPERCASE"), findings.getFirst().arguments());
        assertEquals("INTERLIS.UUIDOID requires lowercase hexadecimal characters (a–f).", findings.getFirst().message());
        assertTrue(findings.getLast().arguments().isEmpty());
        assertEquals("Identifier does not match its OID domain.", findings.getLast().message());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.3", "2.4"})
    void validatesInheritedClassesInTheirConcreteBasket(String version) {
        var schema = compile("""
                INTERLIS %s;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Base = CLASS Item = END Item; CLASS Off = NO OID; END Off; END Base;
                  TOPIC Uuid EXTENDS Base = OID AS INTERLIS.UUIDOID; END Uuid;
                  TOPIC Standard EXTENDS Base = OID AS INTERLIS.STANDARDOID; END Standard;
                  TOPIC Local EXTENDS Base =
                    OID AS INTERLIS.UUIDOID;
                    CLASS Item (EXTENDED) = END Item;
                  END Local;
                END Checks.
                """.formatted(version));
        var validation = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer(schema), ValidationProfile.DATASET)).plan();
        var transfer = validation.transferPlan();
        var queries = schema.queries();
        var adopted = queries.findQualifiedName(QualifiedName.of("Checks", "Base", "Item")).getFirst();
        assertTrue(queries.symbol(adopted).known().orElseThrow().header().oidRules().isEmpty());
        for (String topic : List.of("Uuid", "Standard", "Local")) {
            String owner = topic.equals("Local") ? "Local" : "Base";
            var active = transfer.topic(queries.findQualifiedName(QualifiedName.of("Checks", topic)).getFirst()).orElseThrow();
            var object = transfer.object(queries.findQualifiedName(QualifiedName.of("Checks", owner, "Item")).getFirst())
                    .orElseThrow();
            assertTrue(active.objectTypes().contains(object.symbol()));
            var rule = transfer.objectOidRule(object, active).orElseThrow();
            assertEquals(active.oidRules().getFirst(), rule);
            assertEquals(topic.equals("Standard") ? "INTERLIS.STANDARDOID" : "INTERLIS.UUIDOID",
                    schema.semanticGraph().symbol(rule.domain().orElseThrow()).orElseThrow().name().value());
            for (String id : List.of("Standard00000001", UUID)) {
                boolean old = version.equals("2.3");
                String xtf = old
                        ? "<Checks.%1$s BID=\"b\"><Checks.%2$s.Item TID=\"%3$s\"/><Checks.Base.Off TID=\"off\"/></Checks.%1$s>"
                                .formatted(topic, owner, id)
                        : "<%1$s i:bid=\"b\"><%2$s.Item i:tid=\"%3$s\"/><Off i:tid=\"off\"/></%1$s>"
                                .formatted(topic, owner, id);
                try (var reader = reader(validation, xtf)) {
                    reader.readNext(RUN).orElseThrow();
                    assertInstanceOf(StartBasket.class, reader.readNext(RUN).orElseThrow());
                    var item = assertInstanceOf(ObjectEvent.class, reader.readNext(RUN).orElseThrow()).object();
                    assertEquals(object.symbol(), item.type());
                    assertEquals(id, item.identity().tid().orElseThrow().value());
                    assertEquals(old ? Optional.empty() : Optional.of(new ObjectOid(id)), item.identity().oid());
                    var off = assertInstanceOf(ObjectEvent.class, reader.readNext(RUN).orElseThrow()).object();
                    assertEquals("off", off.identity().tid().orElseThrow().value());
                    assertTrue(off.identity().oid().isEmpty());
                }
                var report = validate(validation, DatasetScope.SUPPLIED_DATASET, primary("source", xtf));
                boolean invalid = topic.equals("Standard") ? !old && id.equals(UUID) : !id.equals(UUID);
                assertEquals(2, report.inspectedObjects());
                assertEquals(invalid ? List.of(ValidationCode.INVALID_OID) : List.of(),
                        report.examples().stream().map(ValidationDiagnostic::code).toList(), topic + "/" + id);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void separatesStableAndLocalKeysAcrossFullInputs(boolean stable) {
        String domain = stable ? "INTERLIS.UUIDOID" : "INTERLIS.NOOID";
        var schema = compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Data =
                    BASKET OID AS INTERLIS.NOOID;
                    CLASS Item = OID AS %s; END Item;
                    CLASS Marker = END Marker;
                    ASSOCIATION Link (OID) =
                      OID AS INTERLIS.NOOID;
                      item -- Item; marker -- Marker;
                    END Link;
                  END Data;
                END Checks.
                """.formatted(domain));
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer(schema), ValidationProfile.DATASET)).plan();
        var data = """
                <Item i:tid="%s"/>
                <Marker i:tid="mark"/>
                <Link i:tid="link"><item i:ref="%s"/><marker i:ref="mark"/></Link>
                """.formatted(UUID, UUID);
        try (var reader = reader(plan, basket("first", data))) {
            reader.readNext(RUN).orElseThrow();
            var start = assertInstanceOf(StartBasket.class, reader.readNext(RUN).orElseThrow());
            assertEquals("first", start.id().value());
            assertTrue(start.stableOid().isEmpty());
            var item = assertInstanceOf(ObjectEvent.class, reader.readNext(RUN).orElseThrow()).object();
            assertEquals(stable ? Optional.of(new ObjectOid(UUID)) : Optional.empty(), item.identity().oid());
            reader.readNext(RUN).orElseThrow();
            var link = assertInstanceOf(ObjectEvent.class, reader.readNext(RUN).orElseThrow()).object();
            assertEquals("link", link.identity().tid().orElseThrow().value());
            assertTrue(link.identity().oid().isEmpty());
            var target = link.data().values().values().stream().map(Reference.class::cast).map(Reference::target)
                    .filter(key -> key.value().equals(UUID)).findFirst().orElseThrow();
            assertEquals(UUID, target.value());
            assertEquals(stable ? ObjectOid.class : TransferId.class, target.getClass());
        }
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET,
                primary("first", basket("first", data)), primary("second", basket("second", data)));
        assertEquals(2, report.inspectedBaskets());
        assertEquals(6, report.inspectedObjects());
        if (stable) {
            assertTrue(report.examples().stream()
                    .anyMatch(diagnostic -> diagnostic.code() == ValidationCode.AMBIGUOUS_OBJECT_IDENTITY));
        } else {
            assertEquals(0, report.detectedViolations(), () -> report.examples().toString());
        }
    }

    @Test
    void resolvesReferencesWhenOnlyTheTargetBasketSuppliesTheOidRule() {
        var schema = compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  TOPIC Base = CLASS Item = END Item; END Base;
                  TOPIC Temporary EXTENDS Base = OID AS INTERLIS.NOOID; END Temporary;
                  TOPIC Stable EXTENDS Base =
                    OID AS INTERLIS.UUIDOID;
                    DEPENDS ON Temporary;
                    STRUCTURE Targets =
                      localItem : REFERENCE TO Item;
                      otherItem : REFERENCE TO (EXTERNAL) Item;
                    END Targets;
                    CLASS Holder = NO OID; targets : Targets; END Holder;
                  END Stable;
                END Checks.
                """);
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                ValidationPlanner.plan(transfer(schema), ValidationProfile.DATASET)).plan();
        var data = """
                <Stable i:bid="stable">
                  <Item i:tid="%1$s"/>
                  <Holder i:tid="holder">
                    <targets><Targets><localItem i:ref="%1$s"/><otherItem i:ref="elsewhere"/></Targets></targets>
                  </Holder>
                </Stable>
                <Temporary i:bid="temporary"><Item i:tid="elsewhere"/></Temporary>
                """.formatted(UUID);
        try (var reader = reader(plan, data)) {
            reader.readNext(RUN).orElseThrow();
            reader.readNext(RUN).orElseThrow();
            reader.readNext(RUN).orElseThrow();
            var holder = assertInstanceOf(ObjectEvent.class, reader.readNext(RUN).orElseThrow()).object();
            var refs = assertInstanceOf(Structured.class, holder.data().values().values().iterator().next());
            var keys = refs.values().values().stream().map(Reference.class::cast).map(Reference::target).toList();
            assertEquals(List.of(new TransferId(UUID, IdOrigin.SOURCE), new TransferId("elsewhere", IdOrigin.SOURCE)), keys);
        }
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("source", data));
        assertEquals(3, report.inspectedObjects());
        assertEquals(0, report.detectedViolations(), () -> report.examples().toString());
    }
}
