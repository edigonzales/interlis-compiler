package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static guru.interlis.validation.DatasetRuleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class InspectionViewTest {
    @Test
    void preservesRepeatedStructureOccurrencesAndTheirRealParents() {
        var plan = plan("""
                STRUCTURE Part = label: TEXT; END Part;
                CLASS Item = code: TEXT; parts: BAG OF Part; END Item;
                VIEW Expanded INSPECTION OF part~Item->parts; =
                  owner := PARENT->code;
                  MANDATORY CONSTRAINT owner == "good" AND part->label == "same";
                END Expanded;
                """);
        var repeated = "<parts><Part><label>same</label></Part></parts>";
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("p", basket("basket",
                "<Item i:tid='a'><code>good</code>" + repeated + repeated + "</Item>"
                        + "<Item i:tid='b'><code>bad</code>" + repeated + "</Item>")));
        assertEquals(1, report.detectedViolations(), report.examples().toString());
        assertEquals("b", report.examples().getFirst().data().tid().orElseThrow().value());
        assertEquals(3, report.coverage().constraints().getFirst().occurrences());
    }

    @Test
    void keepsTransferPositionsInNestedBagsAndListsEvenForEqualValues() {
        var plan = plan("""
                STRUCTURE Point = height: 0..100; END Point;
                STRUCTURE Section = points: LIST OF Point; END Section;
                CLASS Item = sections: BAG OF Section; END Item;
                VIEW Expanded INSPECTION OF point~Item->sections->points; =
                  MANDATORY CONSTRAINT Nonzero: point->height <> 0;
                END Expanded;
                """);
        var item = """
                <Item i:tid="line">
                  <sections><Section/></sections>
                  <sections><Section>
                    <points><Point><height>12</height></Point></points>
                    <points><Point><height>0</height></Point></points>
                    <points><Point><height>0</height></Point></points>
                  </Section></sections>
                </Item>
                """;
        var report = validate(plan, DatasetScope.SUPPLIED_DATASET, primary("input", basket("b", item)));
        assertEquals(2, report.detectedViolations(), report.examples()::toString);
        assertEquals(3, report.coverage().constraints().getFirst().occurrences());
        int index = 2;
        for (var example : report.examples()) {
            var location = example.data();
            assertEquals("line", location.tid().orElseThrow().value());
            var path = location.path();
            assertEquals(4, path.size());
            assertEquals("sections", plan.declarationName(((DataLocation.Slot) path.get(0)).symbol()).last());
            assertEquals(new DataLocation.Index(2), path.get(1));
            assertEquals("points", plan.declarationName(((DataLocation.Slot) path.get(2)).symbol()).last());
            assertEquals(new DataLocation.Index(index++), path.get(3));
        }
        assertEquals(4, index);
    }

    @Test
    void cancellationInterruptsTraversalOfOneLargeBag() {
        var plan = plan("""
                STRUCTURE Part = label: TEXT; END Part;
                CLASS Item = parts: BAG OF Part; END Item;
                VIEW Expanded INSPECTION OF part~Item->parts; =
                  MANDATORY CONSTRAINT part->label == "valid";
                END Expanded;
                """);
        var items = "<parts><Part><label>valid</label></Part></parts>".repeat(200);
        var token = CancellationToken.none();
        try (var store = new InMemoryValidationStorage();
             var run = DatasetValidator.session(plan, DatasetOptions.defaults(), store);
             var input = reader(plan, basket("b", "<Item i:tid='a'>" + items + "</Item>"))) {
            run.readInput(new InputDescriptor(new InputId("input"), InputRole.PRIMARY), input, token);
            var stack = StackWalker.getInstance();
            var visits = new java.util.concurrent.atomic.AtomicInteger();
            CancellationToken stop = () -> stack.walk(frames -> frames.anyMatch(frame ->
                    frame.getClassName().equals(ViewExecutor.class.getName())
                            && frame.getMethodName().equals("inspectPath"))) && visits.incrementAndGet() == 20;
            assertThrows(OperationCancelledException.class, () -> run.finish(stop));
            assertThrows(ValidationStreamException.class, () -> run.finish(token));
        }
    }
}
