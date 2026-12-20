package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferIdentity;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferReader;
import guru.interlis.transfer.TransferValue;
import org.junit.jupiter.api.Test;

import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static guru.interlis.transfer.TransferEvent.BasketKind.FULL;
import static guru.interlis.transfer.TransferEvent.Consistency.COMPLETE;
import static guru.interlis.transfer.TransferIdentity.IdOrigin.SOURCE;
import static guru.interlis.validation.DatasetRuleTestSupport.plan;
import static guru.interlis.validation.DatasetRuleTestSupport.type;
import static guru.interlis.validation.RelationCardinalityTest.validateModel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderedRelationTest {
    private static final String MODEL = """
            CLASS Owner = END Owner;
            CLASS Item = END Item;
            ASSOCIATION Links =
              owner -- {0..*} Owner;
              items (ORDERED) -- {0..*} Item;
            END Links;
            """;

    @Test
    void keepsIndependentOwnerListsAndExactLargePositions() {
        var objects = "<Owner i:tid='o1'/><Owner i:tid='o2'/><Item i:tid='i1'/><Item i:tid='i2'/>";
        var valid = objects + link("o1", "i1", "1") + link("o2", "i2", "1") + link("o1", "i2", "2");
        assertTrue(validateModel(MODEL, "COMPLETE", valid).examples().isEmpty());
        var large = "18446744073709551619";
        var invalid = objects + link("o1", "i1", large) + link("o1", "i2", large) + link("o2", "i1", "1");
        var complete = validateModel(MODEL, "COMPLETE", invalid);
        assertEquals(List.of(ValidationCode.ORDER_POSITION_GAP, ValidationCode.ORDER_POSITION_DUPLICATE),
                complete.examples().stream().map(ValidationDiagnostic::code).toList());
        assertEquals(List.of("1", large), complete.examples().getFirst().arguments());
        var incomplete = validateModel(MODEL, "INCOMPLETE", invalid);
        assertEquals(List.of(ValidationCode.ORDER_POSITION_DUPLICATE),
                incomplete.examples().stream().map(ValidationDiagnostic::code).toList());
    }

    @Test
    void rejectsAStoredOrderPositionLongerThanItsKey() {
        var plan = plan(MODEL);
        var association = plan.transferPlan().object(type(plan, "Links")).orElseThrow();
        var role = association.slots().getLast().symbol();
        try (var store = new InMemoryValidationStorage()) {
            var ordering = new RelationOrdering(store, plan);
            var key = RelationGroups.tupleKey((byte) 1, plan.storedSymbolId(role), List.of(new ObjectHandle(1)),
                            3 * Long.BYTES + Integer.BYTES)
                    .putLong(1).putInt(Integer.MAX_VALUE).putLong(2).putLong(3).array();
            store.table(StorageArea.RULE_KEYS).put(key, new byte[0]);
            assertThrows(UncheckedIOException.class, () -> ordering.check(CancellationToken.none(),
                    (basket, slot) -> true, (source, counterparts, slot, code, complete, arguments) -> {
                        throw new AssertionError("Corrupt order key must not report a finding");
                    }));
        }
    }

    @Test
    void resolvesAnEndpointWithMalformedOrderAndStillDetectsKnownDuplicatePositions() {
        var plan = plan("""
                CLASS Owner = END Owner;
                CLASS Item = amount: 0..100; END Item;
                ASSOCIATION Links =
                  owner -- {0..*} Owner;
                  items (ORDERED) -- {0..*} Item;
                  MANDATORY CONSTRAINT items->amount >= 1;
                END Links;
                """);
        var basket = new TransferIdentity.BasketId("order", SOURCE);
        var invalid = new TransferValue.Invalid("abc", "Invalid order position", 10, 7);
        var first = new TransferValue.Reference(tid("i1"), Optional.empty(), false, Optional.empty(), Optional.of(invalid));
        var report = validate(plan, basket,
                object(plan, basket, "Owner", "o1", Map.of()),
                object(plan, basket, "Item", "i1", Map.of("amount", number(0))),
                object(plan, basket, "Item", "i2", Map.of("amount", number(2))),
                object(plan, basket, "Item", "i3", Map.of("amount", number(3))),
                link(plan, basket, "o1", first),
                link(plan, basket, "o1", reference("i2", 3)),
                link(plan, basket, "o1", reference("i3", 3)));
        assertEquals(7, report.inspectedObjects());
        assertEquals(3, report.detectedViolations());
        assertEquals(List.of(ValidationCode.MALFORMED_TRANSFER_VALUE, ValidationCode.ORDER_POSITION_DUPLICATE,
                ValidationCode.MANDATORY_CONSTRAINT_FALSE), report.examples().stream().map(ValidationDiagnostic::code).toList());
        assertEquals("abc", report.examples().getFirst().arguments().getLast());
        assertEquals(3, report.coverage().constraints().getFirst().occurrences());
        assertEquals(ValidationCoverage.ConstraintStatus.CHECKED, report.coverage().constraints().getFirst().status());
    }

    @Test
    void retainsKnownRelationshipWitnessesButBlocksCountsAndInverseAbsence() {
        var plan = plan(MODEL + """
                CONSTRAINTS OF Owner =
                  MANDATORY CONSTRAINT Witness: DEFINED(items);
                  MANDATORY CONSTRAINT ExactCount: INTERLIS.objectCount(items) == 1;
                END;
                CONSTRAINTS OF Item =
                  MANDATORY CONSTRAINT Inverse: DEFINED(owner);
                END;
                """);
        var basket = new TransferIdentity.BasketId("relation", SOURCE);
        var invalid = new TransferValue.InvalidReference(
                Map.of("ref", new TransferValue.Invalid("", "Invalid reference target", 3, 18)));
        var report = validate(plan, basket,
                object(plan, basket, "Owner", "o1", Map.of()),
                object(plan, basket, "Item", "i1", Map.of()),
                object(plan, basket, "Item", "i2", Map.of()),
                link(plan, basket, "o1", reference("i1", 1)),
                link(plan, basket, "o1", invalid));
        assertEquals(5, report.inspectedObjects());
        assertEquals(1, report.detectedViolations());
        assertEquals(List.of(ValidationCode.MALFORMED_TRANSFER_VALUE),
                report.examples().stream().map(ValidationDiagnostic::code).toList());
        var coverage = report.coverage().constraints();
        assertEquals(1, occurrences(plan, coverage, "Witness", ValidationCoverage.ConstraintStatus.CHECKED));
        assertEquals(1, occurrences(plan, coverage, "ExactCount", ValidationCoverage.ConstraintStatus.INCOMPLETE_CONTEXT));
        assertEquals(1, occurrences(plan, coverage, "Inverse", ValidationCoverage.ConstraintStatus.CHECKED));
        assertEquals(1, occurrences(plan, coverage, "Inverse", ValidationCoverage.ConstraintStatus.INCOMPLETE_CONTEXT));
    }

    @Test
    void reportsBlockedRelationshipCountsWhenTheCounterpartCannotBeRead() {
        // Both order and a finite upper bound need the missing owner. Only order needs it for {0..*}.
        checkBlockedCounts("0..2", 2);
        checkBlockedCounts("0..*", 1);
    }

    private static void checkBlockedCounts(String bounds, int expected) {
        var plan = plan(MODEL.replace("(ORDERED) -- {0..*}", "(ORDERED) -- {" + bounds + "}")
                .replace("END Links;", "  CARDINALITY = {0..1};\nEND Links;"));
        var basket = new TransferIdentity.BasketId("relation", SOURCE);
        var invalid = new TransferValue.InvalidReference(
                Map.of("ref", new TransferValue.Invalid("", "Invalid reference target", 3, 18)));
        var report = validate(plan, basket,
                object(plan, basket, "Owner", "o1", Map.of()),
                object(plan, basket, "Item", "i1", Map.of()),
                object(plan, basket, "Links", null, Map.of("owner", invalid, "items", reference("i1", 3))));
        assertEquals(List.of(ValidationCode.MALFORMED_TRANSFER_VALUE),
                report.examples().stream().map(ValidationDiagnostic::code).toList());
        var association = plan.transferPlan().object(type(plan, "Links")).orElseThrow();
        var items = association.slots().getLast().symbol();
        var blocked = report.coverage().missingRuntimeContext();
        assertEquals(expected, blocked.stream().filter(count -> count.family() == ValidationCoverage.RuleFamily.CARDINALITY
                && count.slot().equals(items)).mapToLong(ValidationCoverage.RuleCount::occurrences).sum());
        assertEquals(1, blocked.stream().filter(count -> count.family() == ValidationCoverage.RuleFamily.CARDINALITY
                && count.slot().equals(association.symbol())).mapToLong(ValidationCoverage.RuleCount::occurrences).sum());
        assertEquals(2, blocked.stream().filter(count -> count.family() == ValidationCoverage.RuleFamily.CARDINALITY).count());
        var gap = blocked.stream().filter(count -> count.slot().equals(items)).findFirst().orElseThrow()
                .relationGap().orElseThrow();
        assertEquals("Links.items", gap.rule());
        assertEquals("i1", gap.example().tid().orElseThrow().value());
    }

    @Test
    void acceptsAnInvalidValueAtAnEmbeddedRole() {
        var plan = plan(MODEL.replace("owner -- {0..*}", "owner -- {0..1}"));
        var basket = new TransferIdentity.BasketId("relation", SOURCE);
        var invalid = new TransferValue.Invalid("abc", "Invalid reference target", 3, 18);
        var ownerRole = plan.transferPlan().object(type(plan, "Links")).orElseThrow().slots().getFirst().symbol();
        var item = object(plan, basket, "Item", "i1", Map.of()).object();
        var withRole = new TransferObject(item.identity(), new TransferValue.Structured(item.type(), Map.of(ownerRole, invalid)));
        var report = validate(plan, basket, object(plan, basket, "Owner", "o1", Map.of()),
                new TransferEvent.ObjectEvent(withRole, Optional.empty(), COMPLETE));
        assertEquals(2, report.inspectedObjects());
        assertEquals(List.of(ValidationCode.MALFORMED_TRANSFER_VALUE),
                report.examples().stream().map(ValidationDiagnostic::code).toList());
        assertEquals(List.of(new DataLocation.Slot(ownerRole)), report.examples().getFirst().data().path());
    }

    private static long occurrences(ValidationPlan plan, List<ValidationCoverage.ConstraintCount> coverage, String name,
                                    ValidationCoverage.ConstraintStatus status) {
        return coverage.stream().filter(count -> count.status() == status
                && plan.symbol(count.constraint().symbol()).orElseThrow().name().value().equals(name))
                .mapToLong(ValidationCoverage.ConstraintCount::occurrences).sum();
    }

    private static TransferIdentity.TransferId tid(String value) {
        return new TransferIdentity.TransferId(value, SOURCE);
    }

    private static TransferValue.Reference reference(String target, long position) {
        return new TransferValue.Reference(tid(target), Optional.empty(), false,
                position == 0 ? Optional.empty() : Optional.of(BigInteger.valueOf(position)));
    }

    private static TransferValue.NumberValue number(long value) {
        return new TransferValue.NumberValue(Long.toString(value), BigDecimal.valueOf(value));
    }

    private static TransferEvent.ObjectEvent link(ValidationPlan plan, TransferIdentity.BasketId basket, String owner,
                                                   TransferValue item) {
        return object(plan, basket, "Links", null, Map.of("owner", reference(owner, 0), "items", item));
    }

    private static TransferEvent.ObjectEvent object(ValidationPlan plan, TransferIdentity.BasketId basket, String typeName,
                                                     String id, Map<String, TransferValue> fields) {
        var symbol = type(plan, typeName);
        var descriptor = plan.transferPlan().object(symbol).orElseThrow();
        var bySlot = new LinkedHashMap<guru.interlis.model.SymbolRef, TransferValue>();
        for (var slot : descriptor.slots()) {
            var member = plan.symbol(slot.symbol().symbol()).orElseThrow();
            if (fields.containsKey(member.name().value())) {
                bySlot.put(slot.symbol(), fields.get(member.name().value()));
            }
        }
        var identity = new TransferIdentity(basket, Optional.empty(), Optional.ofNullable(id).map(OrderedRelationTest::tid),
                Optional.empty(), Optional.empty());
        return new TransferEvent.ObjectEvent(new TransferObject(identity, new TransferValue.Structured(symbol, bySlot)),
                Optional.empty(), COMPLETE);
    }

    private static ValidationReport validate(ValidationPlan plan, TransferIdentity.BasketId basket,
                                              TransferEvent.ObjectEvent... objects) {
        var model = plan.transferPlan().model(plan.rootModels().getFirst()).orElseThrow();
        var events = new ArrayList<TransferEvent>();
        events.add(new TransferEvent.StartTransfer(Optional.empty(), Optional.empty(), Optional.empty(),
                List.of(new TransferEvent.ModelDeclaration(model.symbol(), model.languageVersion(),
                        Optional.empty(), Optional.empty()))));
        events.add(new TransferEvent.StartBasket(basket, model.topics().getFirst(), List.of(), FULL, COMPLETE,
                Optional.empty(), Optional.empty(), Optional.empty(), List.of()));
        events.addAll(List.of(objects));
        events.add(new TransferEvent.EndBasket(basket));
        events.add(new TransferEvent.EndTransfer());
        var cursor = events.iterator();
        var token = CancellationToken.none();
        try (var store = new InMemoryValidationStorage();
             var run = DatasetValidator.session(plan, DatasetOptions.defaults(), store);
             var reader = new TransferReader(plan.transferPlan()) {
                 @Override protected Optional<TransferEvent> readEvent(CancellationToken cancellation) {
                     return cursor.hasNext() ? Optional.of(cursor.next()) : Optional.empty();
                 }

                 @Override protected void release() { }
             }) {
            run.readInput(new InputDescriptor(new InputId("primary"), InputRole.PRIMARY), reader, token);
            return run.finish(token);
        }
    }

    private static String link(String owner, String item, String position) {
        return "<Links><owner i:ref='%s'/><items i:ref='%s' i:order_pos='%s'/></Links>"
                .formatted(owner, item, position);
    }
}
