package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CollectionKind;
import guru.interlis.transfer.TransferValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static guru.interlis.validation.DatasetRuleTestSupport.*;
import static guru.interlis.validation.ValidationCoverage.ConstraintStatus.*;
import static org.junit.jupiter.api.Assertions.*;

class ElementCountTest {
    @Test
    void omittedBagsAndListsHaveZeroElementsButRemainUndefined() {
        for (var version : List.of("2.3", "2.4")) {
            var plan = plan(version, """
                    STRUCTURE Part = END Part;
                    CLASS Item =
                      bagParts: BAG {0..*} OF Part;
                      listParts: LIST {0..*} OF Part;
                      MANDATORY CONSTRAINT INTERLIS.elementCount(bagParts) == 0;
                      MANDATORY CONSTRAINT INTERLIS.elementCount(listParts) == 0;
                      MANDATORY CONSTRAINT NOT (DEFINED(bagParts) OR DEFINED(listParts));
                    END Item;
                    """);
            var item = new TransferValue.Structured(type(plan, "Item"), Map.of());
            var report = validateRow(plan, item);
            assertEquals(0, report.detectedViolations(), report.examples()::toString);
            assertEquals(List.of(CHECKED, CHECKED, CHECKED), statuses(report));
            assertTrue(item.values().isEmpty());
        }
    }

    @Test
    void countsExplicitEmptyCollectionsAndEachDuplicateOccurrence() {
        for (var kind : CollectionKind.values()) {
            var plan = plan("""
                    STRUCTURE Part = END Part;
                    CLASS Item =
                      parts: %s {0..*} OF Part;
                      MANDATORY CONSTRAINT INTERLIS.elementCount(parts) == 0;
                      MANDATORY CONSTRAINT INTERLIS.elementCount(parts) == 3;
                    END Item;
                    """.formatted(kind));
            var part = new TransferValue.Structured(type(plan, "Part"), Map.of());
            for (int size : List.of(0, 3)) {
                var value = new TransferValue.Repeated(kind, java.util.Collections.nCopies(size, part));
                var report = validateRow(plan, singleField(plan, "Item", value));
                assertEquals(List.of(CHECKED, CHECKED), statuses(report));
                assertEquals(1, report.detectedViolations(), report.examples()::toString);
                var failed = report.examples().getFirst();
                assertEquals(ValidationCode.MANDATORY_CONSTRAINT_FALSE, failed.code());
                assertEquals(report.coverage().constraints().get(size == 0 ? 1 : 0).constraint(),
                        failed.rule().declaration());
            }
            var undefined = validateRow(plan, singleField(plan, "Item", TransferValue.Undefined.INSTANCE));
            assertEquals(List.of(UNDEFINED_BY_DATA, UNDEFINED_BY_DATA), statuses(undefined));
        }
    }

    @Test
    void neverInfersAnEmptyCollectionFromAnIncompleteBasketOrObject() {
        var model = """
                STRUCTURE Part = END Part;
                CLASS Item =
                  parts: BAG OF Part;
                  MANDATORY CONSTRAINT INTERLIS.elementCount(parts) > 0;
                END Item;
                """;
        var incompleteBasket = validate(plan(model), DatasetScope.SUPPLIED_DATASET, primary("data", """
                <Data i:bid="one" i:consistency="INCOMPLETE"><Item i:tid="a"/></Data>
                """));
        var incompleteObject = validate(plan("2.3", model), DatasetScope.SUPPLIED_DATASET, primary("data", """
                <Checks.Data BID="two"><Checks.Data.Item TID="b" CONSISTENCY="INCOMPLETE"/></Checks.Data>
                """));
        for (var report : List.of(incompleteBasket, incompleteObject)) {
            assertEquals(0, report.detectedViolations(), report.examples()::toString);
            assertEquals(List.of(MISSING_RUNTIME_CONTEXT), statuses(report));
        }
    }

    @Test
    void missingParentStructureAndMissingListEntryAreNotEmptyChildBags() {
        var plan = plan("""
                STRUCTURE Part = END Part;
                STRUCTURE Grouping = parts: BAG OF Part; END Grouping;
                CLASS Item =
                  details: Grouping;
                  groups: LIST OF Grouping;
                  MANDATORY CONSTRAINT INTERLIS.elementCount(details->parts) > 0;
                  MANDATORY CONSTRAINT INTERLIS.elementCount(groups[1]->parts) > 0;
                END Item;
                """);
        var missing = validate(plan, DatasetScope.SUPPLIED_DATASET,
                primary("data", basket("objects", "<Item i:tid='a'/>")));
        assertEquals(0, missing.detectedViolations());
        assertEquals(List.of(UNDEFINED_BY_DATA, UNDEFINED_BY_DATA), statuses(missing));
        var present = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("data", basket("objects", """
                <Item i:tid="a"><details><Grouping/></details><groups><Grouping/></groups></Item>
                """)));
        assertEquals(2, present.detectedViolations(), present.examples()::toString);
        assertEquals(List.of(CHECKED, CHECKED), statuses(present));
    }

    @Test
    void onlyCountsAnOmittedCollectionAfterResolvingItsOwner() {
        var plan = plan("""
                STRUCTURE Part = END Part;
                CLASS Owner = parts: BAG OF Part; END Owner;
                STRUCTURE Pointer =
                  link: REFERENCE TO Owner;
                  MANDATORY CONSTRAINT INTERLIS.elementCount(link->parts) > 0;
                END Pointer;
                CLASS Item = pointer: Pointer; END Item;
                """);
        var item = "<Item i:tid='x'><pointer><Pointer><link i:ref='y'/></Pointer></pointer></Item>";
        var missing = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("data", basket("objects", item)));
        assertEquals(List.of(ValidationCode.REFERENCE_TARGET_MISSING),
                missing.examples().stream().map(ValidationDiagnostic::code).toList());
        assertEquals(List.of(MISSING_RUNTIME_CONTEXT), statuses(missing));
        var found = validate(plan, DatasetScope.SUPPLIED_DATASET,
                primary("data", basket("objects", item + "<Owner i:tid='y'/>")));
        assertEquals(List.of(ValidationCode.MANDATORY_CONSTRAINT_FALSE),
                found.examples().stream().map(ValidationDiagnostic::code).toList());
        assertEquals(List.of(CHECKED), statuses(found));
    }

    private static List<ValidationCoverage.ConstraintStatus> statuses(ValidationReport report) {
        return report.coverage().constraints().stream().map(ValidationCoverage.ConstraintCount::status).toList();
    }

    private static ValidationReport validateRow(ValidationPlan plan, TransferValue.Structured row) {
        var token = CancellationToken.none();
        try (var reader = neutralReader(plan, "data", row);
             var storage = new InMemoryValidationStorage();
             var run = DatasetValidator.session(plan, DatasetOptions.defaults(), storage)) {
            run.readInput(new InputDescriptor(new InputId("data"), InputRole.PRIMARY), reader, token);
            return run.finish(token);
        }
    }
}
