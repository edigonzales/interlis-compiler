package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CollectionKind;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.TypeKind;
import guru.interlis.transfer.TransferValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static guru.interlis.validation.DatasetRuleTestSupport.*;
import static guru.interlis.validation.ValidationPlannerTest.compile;
import static guru.interlis.validation.ValidationPlannerTest.transfer;
import static org.junit.jupiter.api.Assertions.*;

class ValidationFunctionProviderTest {
    private static final String MODEL = """
            INTERLIS 2.4;
            MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
              FUNCTION valid(amount: NUMERIC): BOOLEAN;
              TOPIC Data =
                CLASS Item = amount: 0..10; unused: TEXT; END Item;
                VIEW Measured PROJECTION OF item~Item; =
                  doubled := item->amount + item->amount;
                  MANDATORY CONSTRAINT Result: valid(doubled);
                END Measured;
              END Data;
            END Checks.
            """;

    @Test
    void preparesOnceAndRetainsOnlyTheRequiredProjectionInput() {
        var preparations = new AtomicInteger();
        var schema = compile(MODEL);
        var registry = new FunctionRegistry(schema);
        ValidationFunctionProvider provider = functions -> functions.register("Checks.valid", "1",
                List.of(TypeKind.NUMERIC), TypeKind.BOOLEAN, "example.valid", "1", new ValidationFunction() {
                    @Override
                    public ValidationFunction prepare(CompiledSchema model, FunctionCallExpression call) {
                        assertSame(schema, model);
                        assertEquals(1, call.children().size());
                        preparations.incrementAndGet();
                        return (args, context, token) -> {
                            assertEquals("row", context.location().tid().orElseThrow().value());
                            var value = (TransferValue.NumberValue) args.getFirst();
                            return new TransferValue.BooleanValue(value.exactValue().intValueExact() == 4);
                        };
                    }

                    @Override
                    public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
                        return fail("Unprepared call");
                    }
                });
        provider.register(registry);
        var plan = ready(registry);
        var item = type(plan, "Item");
        assertEquals(Set.of(plan.object(item).fields().getFirst().slot().symbol()), plan.retention().slots(item));
        for (int amount : List.of(1, 2)) {
            var input = primary("primary", basket("basket", "<Item i:tid='row'><amount>" + amount
                    + "</amount><unused>unused</unused></Item>"));
            var report = validate(plan, DatasetScope.SUPPLIED_DATASET, input);
            assertEquals(amount == 2 ? 0 : 1, report.detectedViolations());
            assertEquals(ValidationCoverage.ConstraintStatus.CHECKED, report.coverage().constraints().getFirst().status());
        }
        assertEquals(1, preparations.get());
        assertThrows(IllegalArgumentException.class, () -> provider.register(registry));
    }

    @Test
    void passesTheFilteredProjectionWithCalculatedFieldsAndOriginalIdentityOnce() {
        var schema = compile(MODEL.replace("amount: NUMERIC", "rows: OBJECTS OF ANYCLASS; field: ATTRIBUTE OF @rows")
                .replace("MANDATORY CONSTRAINT Result: valid(doubled);",
                        "SET CONSTRAINT Result: WHERE doubled > 2: valid(ALL, >>doubled);"));
        var field = schema.queries().findQualifiedName(QualifiedName.of("Checks", "Data", "Measured", "doubled")).getFirst();
        var registry = new FunctionRegistry(schema);
        var calls = new AtomicInteger();
        var seen = new java.util.ArrayList<String>();
        ValidationFunction.WithObjectSets function = (args, context, token) -> {
            calls.incrementAndGet();
            assertTrue(context.location().tid().isEmpty());
            assertEquals(2, args.size());
            assertTrue(args.isObjectSet(0));
            assertThrows(IllegalArgumentException.class, () -> args.value(0));
            assertEquals("doubled", assertInstanceOf(TransferValue.AttributePath.class, args.value(1)).name().last());
            args.forEachObject(0, row -> {
                var value = assertInstanceOf(TransferValue.NumberValue.class, row.attribute(field));
                seen.add(row.location().tid().orElseThrow().value() + "=" + value.exactValue().intValueExact());
            });
            return new TransferValue.BooleanValue(!seen.isEmpty());
        };
        registry.register("Checks.valid", "1", List.of(TypeKind.OBJECT_SET, TypeKind.ATTRIBUTE_PATH),
                TypeKind.BOOLEAN, "example", "1", function);
        var plan = ready(registry);
        var input = primary("p", basket("a", "<Item i:tid='x'><amount>1</amount></Item>"
                + "<Item i:tid='y'><amount>2</amount></Item>") + basket("b", "<Item i:tid='z'><amount>3</amount></Item>"));
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET, input,
                reference("other", basket("c", "<Item i:tid='ref'><amount>4</amount></Item>")));
        assertEquals(0, report.detectedViolations());
        assertEquals(List.of("y=4", "z=6"), seen);
        assertEquals(1, calls.get());
        seen.clear();
        var empty = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("empty", basket("d", "")));
        assertEquals(ValidationCode.SET_CONSTRAINT_FALSE, empty.examples().getFirst().code());
        assertEquals(2, calls.get());
        var partial = validate(plan, DatasetScope.PARTIAL_DATASET, input);
        assertEquals(ValidationCoverage.ConstraintStatus.MISSING_RUNTIME_CONTEXT,
                partial.coverage().constraints().getFirst().status());
        assertEquals(2, calls.get());
    }

    @Test
    void rejectsMissingNamesWrongVersionsAndIncompatibleSignaturesBeforeReading() {
        var registry = new FunctionRegistry(compile(MODEL));
        ValidationFunction function = (args, context, cancellation) -> fail();
        for (var name : List.of("Other.valid", "Checks.Data.Item", "INTERLIS.len")) {
            assertThrows(IllegalArgumentException.class, () -> registry.register(name, "1", List.of(TypeKind.NUMERIC),
                    TypeKind.BOOLEAN, "example", "1", function));
        }
        assertThrows(IllegalArgumentException.class, () -> registry.register("Checks.valid", "2", List.of(TypeKind.NUMERIC),
                TypeKind.BOOLEAN, "example", "1", function));
        assertThrows(IllegalArgumentException.class, () -> registry.register("Checks.valid", "1", List.of(TypeKind.TEXT),
                TypeKind.BOOLEAN, "example", "1", function));
        assertThrows(IllegalArgumentException.class, () -> registry.register("Checks.valid", "1", List.of(TypeKind.NUMERIC),
                TypeKind.NUMERIC, "example", "1", function));
        assertTrue(registry.bindings().functions().isEmpty());
    }

    @Test
    void readsTheCalculatedAttributeOfTheVirtualRow() {
        var schema = compile(MODEL.replace("amount: NUMERIC", "row: ANYSTRUCTURE; field: ATTRIBUTE OF @row")
                .replace("valid(doubled)", "valid(THIS, >>doubled)"));
        var attr = schema.queries().findQualifiedName(QualifiedName.of("Checks", "Data", "Measured", "doubled")).getFirst();
        var registry = new FunctionRegistry(schema);
        registry.register("Checks.valid", "1", List.of(TypeKind.STRUCTURE_VALUE, TypeKind.ATTRIBUTE_PATH),
                TypeKind.BOOLEAN, "example", "1", (args, context, cancellation) -> {
                    var path = assertInstanceOf(TransferValue.AttributePath.class, args.getLast());
                    assertEquals("doubled", path.name().last());
                    var row = assertInstanceOf(TransferValue.Structured.class, args.getFirst());
                    var height = assertInstanceOf(TransferValue.NumberValue.class, context.attribute(row, attr));
                    return new TransferValue.BooleanValue(height.exactValue().intValueExact() > 4);
                });
        var plan = ready(registry);
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("p", basket("basketB",
                "<Item i:tid='row'><amount>2</amount></Item>")));
        assertEquals(1, report.detectedViolations());
        assertEquals(ValidationCode.MANDATORY_CONSTRAINT_FALSE, report.examples().getFirst().code());
    }

    @Test
    void reusesOnlyDeterministicCallsWithConstantArguments() {
        for (boolean deterministic : List.of(false, true)) {
            var schema = compile(MODEL.replace("valid(doubled)", "valid(1) AND valid(doubled)"));
            var calls = new AtomicInteger();
            var registry = new FunctionRegistry(schema);
            registry.register("Checks.valid", "1", List.of(TypeKind.NUMERIC), TypeKind.BOOLEAN, "test", "1",
                    new ValidationFunction() {
                        @Override public boolean requiresDataset() { return true; }
                        @Override public boolean deterministic() { return deterministic; }
                        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context,
                                                                 CancellationToken token) {
                            calls.incrementAndGet();
                            var amount = (TransferValue.NumberValue) args.getFirst();
                            return new TransferValue.BooleanValue(amount.exactValue().intValueExact() < 3);
                        }
                    });
            var report = validate(ready(registry), DatasetScope.SUPPLIED_DATASET, primary("p", basket("basketB", """
                    <Item i:tid="a"><amount>1</amount></Item><Item i:tid="b"><amount>2</amount></Item>
                    """)));
            assertEquals(1, report.detectedViolations());
            assertEquals("b", report.examples().getFirst().data().tid().orElseThrow().value());
            assertEquals(deterministic ? 3 : 4, calls.get());
        }
    }

    @Test
    void seesReferenceDataOnlyInTheCurrentDataset() {
        var schema = compile(MODEL);
        var registry = new FunctionRegistry(schema);
        var type = schema.queries().findQualifiedName(QualifiedName.of("Checks", "Data", "Item")).getFirst();
        registry.register("Checks.valid", "1", List.of(TypeKind.NUMERIC), TypeKind.BOOLEAN,
                "example", "1", new ValidationFunction() {
                    @Override public boolean requiresDataset() { return true; }
                    @Override
                    public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
                        var count = new AtomicInteger();
                        context.forEachObject(type, item -> count.incrementAndGet());
                        return new TransferValue.BooleanValue(count.get() == 2);
                    }
                });
        var plan = ready(registry);
        var data = primary("data", basket("basketA", "<Item i:tid='a'><amount>3</amount></Item>"));
        var other = reference("ref", basket("basketB", "<Item i:tid='b'><amount>2</amount></Item>"));
        assertEquals(0, validate(plan, DatasetScope.SUPPLIED_DATASET, data, other).detectedViolations());
        assertEquals(1, validate(plan, DatasetScope.SUPPLIED_DATASET, data).detectedViolations());
        assertEquals(ValidationCoverage.ConstraintStatus.MISSING_RUNTIME_CONTEXT,
                validate(plan, DatasetScope.PARTIAL_DATASET, data).coverage().constraints().getFirst().status());
    }

    @Test
    void passesAllLinkedObjectsIncludingTheThirdOne() {
        var registry = new FunctionRegistry(compile("""
                INTERLIS 2.4;
                MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                  FUNCTION check(rows: ANYSTRUCTURE): BOOLEAN;
                  TOPIC Data =
                    CLASS Parent = END Parent;
                    CLASS Item = END Item;
                    ASSOCIATION Link =
                      parent -- {1} Parent;
                      items -- {0..*} Item;
                    END Link;
                    CONSTRAINTS OF Parent =
                      MANDATORY CONSTRAINT check(items);
                    END;
                  END Data;
                END Checks.
                """));
        registry.register("Checks.check", "1", List.of(TypeKind.STRUCTURE_VALUE), TypeKind.BOOLEAN, "example", "1",
                (args, context, token) -> {
                    var rows = assertInstanceOf(TransferValue.Repeated.class, args.getFirst());
                    assertEquals(3, rows.values().size());
                    return new TransferValue.BooleanValue(false);
                });
        var report = validate(ready(registry), DatasetScope.SUPPLIED_DATASET, primary("p", basket("basketB", """
                <Parent i:tid="p"/>
                <Item i:tid="a"><parent i:ref="p"/></Item>
                <Item i:tid="b"><parent i:ref="p"/></Item>
                <Item i:tid="c"><parent i:ref="p"/></Item>
                """)));
        assertEquals(1, report.detectedViolations());
        assertEquals(ValidationCode.MANDATORY_CONSTRAINT_FALSE, report.examples().getFirst().code());
    }

    @Test
    void nestedFunctionResultRemainsAStructureCollectionAtTheNextCall() {
        var registry = new FunctionRegistry(compile("""
                INTERLIS 2.4;
                MODEL Checks AT "https://example.org" VERSION "1" =
                  STRUCTURE Part = label: TEXT; END Part;
                  FUNCTION keep(items: BAG OF ANYSTRUCTURE): BAG OF ANYSTRUCTURE;
                  FUNCTION valid(items: ANYSTRUCTURE): BOOLEAN;
                  TOPIC Data =
                    CLASS Item = parts: BAG OF Part; END Item;
                    VIEW Measured PROJECTION OF item~Item; =
                      ALL OF item;
                      MANDATORY CONSTRAINT valid(keep(parts));
                    END Measured;
                  END Data;
                END Checks.
                """));
        registry.register("Checks.keep", "1", List.of(TypeKind.COLLECTION), TypeKind.COLLECTION, "example", "1",
                (args, context, token) -> args.getFirst());
        registry.register("Checks.valid", "1", List.of(TypeKind.STRUCTURE_VALUE), TypeKind.BOOLEAN, "example", "1",
                (args, context, token) -> {
                    var rows = assertInstanceOf(TransferValue.Repeated.class, args.getFirst());
                    assertEquals(CollectionKind.BAG, rows.kind());
                    assertEquals(2, rows.values().size());
                    return new TransferValue.BooleanValue(false);
                });
        var report = validate(ready(registry), DatasetScope.SUPPLIED_DATASET, primary("p", basket("basketB", """
                <Item i:tid="a"><parts><Part><label>one</label></Part></parts>
                <parts><Part><label>two</label></Part></parts></Item>
                """)));
        assertEquals(1, report.detectedViolations());
        assertEquals(ValidationCode.MANDATORY_CONSTRAINT_FALSE, report.examples().getFirst().code());
    }

    @Test
    void retainsMultiplicityAndOrderingForStructureArguments() {
        for (var kind : CollectionKind.values()) {
            var registry = new FunctionRegistry(compile("""
                    INTERLIS 2.4;
                    MODEL Checks (en) AT "https://example.org/checks" VERSION "1" =
                      STRUCTURE Part = label: TEXT; END Part;
                      FUNCTION check(rows: ANYSTRUCTURE): BOOLEAN;
                      TOPIC Data =
                        CLASS Item =
                          parts: %s OF Part;
                          MANDATORY CONSTRAINT check(parts);
                        END Item;
                      END Data;
                    END Checks.
                    """.formatted(kind)));
            registry.register("Checks.check", "1", List.of(TypeKind.STRUCTURE_VALUE), TypeKind.BOOLEAN, "example", "1",
                    (args, context, token) -> {
                        var rows = assertInstanceOf(TransferValue.Repeated.class, args.getFirst());
                        assertEquals(kind, rows.kind());
                        assertEquals(List.of("second", "first"), rows.values().stream()
                                .map(TransferValue.Structured.class::cast)
                                .map(row -> (TransferValue.Text) row.values().values().iterator().next())
                                .map(TransferValue.Text::value).toList());
                        return new TransferValue.BooleanValue(false);
                    });
            var report = validate(ready(registry), DatasetScope.SUPPLIED_DATASET, primary("p", basket("basketB", """
                    <Item i:tid="a"><parts><Part><label>second</label></Part></parts>
                    <parts><Part><label>first</label></Part></parts></Item>
                    """)));
            assertEquals(1, report.detectedViolations());
            assertEquals(ValidationCode.MANDATORY_CONSTRAINT_FALSE, report.examples().getFirst().code());
        }
    }

    private static ValidationPlan ready(FunctionRegistry registry) {
        return assertInstanceOf(ValidationPlanningResult.Ready.class, ValidationPlanner.plan(
                transfer(registry.schema()), ValidationProfile.DATASET, registry.bindings())).plan();
    }
}
