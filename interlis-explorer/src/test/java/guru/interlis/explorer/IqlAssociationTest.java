package guru.interlis.explorer;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferValue;
import guru.interlis.xtf24.Xtf24Reader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static guru.interlis.explorer.IqlTest.*;
import static org.junit.jupiter.api.Assertions.*;

class IqlAssociationTest {
    @TempDir Path directory;
    private static final CancellationToken RUN = CancellationToken.none();

    private DuckDbStore open(TransferPlan plan, String xml) throws Exception {
        var file = directory.resolve("relations.duckdb");
        try (var store = DuckDbStore.open(file, plan);
             var reader = new Xtf24Reader(plan, new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))) {
            store.importTransfer(reader, RUN);
        }
        return DuckDbStore.openReadOnly(file, plan);
    }

    private static List<List<String>> rows(DuckDbStore store, String text) throws Exception {
        return new ExplorerQueries(store).execute(ExplorerQueries.Mode.IQL, text, new ExplorerQueries.Cancellation()).rows();
    }

    private static String model() throws Exception { return Files.readString(fixture("RelationsDemo.ili")); }
    private static String data() throws Exception { return Files.readString(fixture("relations-demo.xtf")); }

    @Test
    void oneParticipantOfATernaryLinkDoesNotDetermineTheTarget() throws Exception {
        var plan = plan("RelationsDemo", model().replace("ASSOCIATION Review", """
                CLASS Project = END Project;
                ASSOCIATION Review""").replace("subject -- {0..*} Item;", "subject -- {1} Item; project -- {1} Project;"));
        var xml = data().replace("<reviewer", "<project i:ref=\"a\"/><reviewer").replace("</Data>", """
                <Project i:tid="a"/><Project i:tid="b"/>
                <Review i:tid="r2"><subject i:ref="i2"/><project i:ref="b"/><reviewer i:ref="p1"/></Review>
                </Data>""");
        try (var store = open(plan, xml)) {
            assertEquals(List.of(List.of("2")), rows(store, "SELECT ELEMENT_COUNT(subject) FROM Parent"));
            assertEquals(List.of(List.of("i1"), List.of("i2")), rows(store, "SELECT subject FROM Review"));
            assertEquals(List.of(List.of("i1"), List.of("i2")),
                    rows(store, "SELECT TID(i) FROM Parent EXPAND subject AS i"));
            assertThrows(Iql.QueryException.class, () -> Iql.compile(plan, "SELECT subject->title FROM Parent", 5));
        }
    }

    @Test
    void retainsCellAndRowOriginsForEmbeddedLinks() throws Exception {
        try (var store = open(plan("RelationsDemo"), data());
             var rows = store.query("SELECT a->note, BID(a) FROM Parent EXPAND \\items AS a",
                     QueryOptions.defaults(), RUN)) {
            assertTrue(rows.next());
            var link = rows.occurrence().orElseThrow();
            assertFalse(link.valuePath().isEmpty());
            var note = rows.occurrence(0).orElseThrow();
            assertEquals(link.sourcePosition(), note.sourcePosition());
            assertTrue(note.valuePath().startsWith(link.valuePath() + "/"));
            assertEquals(new TransferValue.Text("linked"), rows.sourceValue(0).orElseThrow());
            assertEquals("b1", rows.getString(1));
        }
    }

    @Test
    void accessesIndividualLinksWithoutBorrowingTheOwnersIdentity() throws Exception {
        var plan = plan("RelationsDemo", model().replace("subject -- {0..*}", "subject -- {0..1}"));
        try (var store = open(plan, data());
             var rows = store.query("SELECT \\subject, TID(\\subject), \\subject->remark FROM Parent",
                     QueryOptions.defaults(), RUN)) {
            assertTrue(rows.next());
            assertEquals("r1", rows.getString(1));
            assertEquals("", rows.occurrence(0).orElseThrow().valuePath());
            assertInstanceOf(TransferValue.Structured.class, rows.sourceValue(0).orElseThrow());
            assertEquals(new TransferValue.Text("reviewed"), rows.sourceValue(2).orElseThrow());
        }
    }

    @Test
    void navigatesEmbeddedAndIndependentLinksBeforeResolvingTheirTargets() throws Exception {
        var plan = plan("RelationsDemo");
        var xml = data().replace("</Data>", """
                <Parent i:tid="p2"/>
                <Review i:tid="r2"><subject i:ref="lost"/><reviewer i:ref="p1"/></Review>
                <Review i:tid="r3"><reviewer i:ref="p1"/></Review>
                <Review i:tid="r4"><subject i:ref="p1"/><reviewer i:ref="p1"/></Review>
                </Data>""");
        try (var store = open(plan, xml)) {
            assertEquals(List.of(List.of("p1", "1", "4", "4"), List.of("p2", "0", "0", "0")), rows(store, """
                    SELECT TID(p), ELEMENT_COUNT(subject), ELEMENT_COUNT(p->\\subject), INTERLIS.objectCount(\\subject)
                    FROM Parent p"""));
            assertEquals(List.of(List.of("r1", "VALUE"), List.of("r2", "UNRESOLVED"), List.of("r3", "MISSING"),
                    List.of("r4", "INCOMPATIBLE")), rows(store, """
                    SELECT TID(r), STATE(r->subject) FROM Parent p EXPAND p->\\subject AS r"""));
            assertEquals(List.of(List.of("linked", "NULL", "p1")), rows(store, """
                    SELECT a->note, TID(a), TID(a->parent) FROM Parent EXPAND \\items AS a"""));
            assertEquals(List.of(List.of("linked", "VALUE"), List.of("NULL", "MISSING")), rows(store, """
                    SELECT i->\\parent->note, STATE(\\parent) FROM Item i"""));
            assertEquals(List.of(List.of("5")), rows(store,
                    "SELECT COUNT(*) FROM Parent LEFT EXPAND \\subject AS r"));
        }
    }
}
