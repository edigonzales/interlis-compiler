package guru.interlis.explorer;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferPlan;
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
}
