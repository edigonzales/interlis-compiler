package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static guru.interlis.validation.DatasetRuleTestSupport.*;
import static guru.interlis.validation.ValidationCode.*;
import static org.junit.jupiter.api.Assertions.*;

class ValidationDiagnosticSinkTest {
    private static final CancellationToken RUN = CancellationToken.none();
    private static final ValidationOptions ONE = new ValidationOptions(1, true);

    @Test
    void localSessionEmitsAllFindingsInOrderAndOnlyRetainsTheFirst() {
        var transfer = plan("CLASS Item = name : MANDATORY TEXT*3; END Item;").transferPlan();
        var plan = assertInstanceOf(ValidationPlanningResult.Ready.class, ValidationPlanner.plan(transfer)).plan();
        var input = basket("b", """
                <Item i:tid="a"><name>long</name></Item>
                <Item i:tid="b2"><name>longer</name></Item>
                """);
        var diagnostics = new ArrayList<ValidationDiagnostic>();
        try (var reader = reader(plan, input);
             var session = LocalValidator.session(plan, ONE, diagnostics::add)) {
            for (var next = reader.readNext(RUN); next.isPresent(); next = reader.readNext(RUN)) {
                session.accept(next.orElseThrow(), RUN);
            }
            assertEquals(List.of("a", "b2"), diagnostics.stream()
                    .map(d -> d.data().tid().orElseThrow().value()).toList());
            var report = session.finish();
            assertEquals(2, report.detectedViolations());
            assertEquals(List.of(diagnostics.getFirst()), report.examples());
            assertEquals(2, diagnostics.size());
        }
        var failure = new IllegalStateException("sink");
        try (var reader = reader(plan, input);
             var session = LocalValidator.session(plan, ONE, diagnostic -> { throw failure; })) {
            session.accept(reader.readNext(RUN).orElseThrow(), RUN);
            session.accept(reader.readNext(RUN).orElseThrow(), RUN);
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> session.accept(reader.readNext(RUN).orElseThrow(), RUN)));
            assertThrows(IllegalStateException.class, session::finish);
        }
    }

    @Test
    void datasetSessionStreamsReadAndFinishFindingsAndBecomesTerminalOnSinkFailure() {
        var plan = plan("CLASS Item = number : 0..10; UNIQUE number; END Item;");
        var input = primary("one", basket("b", """
                <Item i:tid="a"><number>invalid</number></Item>
                <Item i:tid="c"><number>3</number></Item>
                <Item i:tid="d"><number>3</number></Item>
                """));
        var options = new DatasetOptions(ONE, DatasetScope.SUPPLIED_DATASET);
        var diagnostics = new ArrayList<ValidationDiagnostic>();
        try (var storage = new InMemoryValidationStorage();
             var session = DatasetValidator.session(plan, options, storage, diagnostics::add);
             var reader = reader(plan, input.baskets())) {
            session.readInput(input.descriptor(), reader, RUN);
            assertEquals(List.of(MALFORMED_TRANSFER_VALUE), diagnostics.stream().map(ValidationDiagnostic::code).toList());
            var report = session.finish(RUN);
            assertEquals(List.of(MALFORMED_TRANSFER_VALUE, DATASET_UNIQUE_DUPLICATE),
                    diagnostics.stream().map(ValidationDiagnostic::code).toList());
            assertEquals(List.of(diagnostics.getFirst()), report.examples());
            assertEquals(2, report.detectedViolations());
        }
        var failure = new IllegalStateException("sink");
        try (var storage = new InMemoryValidationStorage();
             var session = DatasetValidator.session(plan, options, storage, diagnostic -> {
                 if (diagnostic.code() == DATASET_UNIQUE_DUPLICATE) throw failure;
             });
             var reader = reader(plan, input.baskets())) {
            session.readInput(input.descriptor(), reader, RUN);
            assertSame(failure, assertThrows(IllegalStateException.class, () -> session.finish(RUN)));
            assertEquals(2, session.findings().detectedViolations());
            assertThrows(IllegalStateException.class, () -> session.finish(RUN));
        }
    }
}
