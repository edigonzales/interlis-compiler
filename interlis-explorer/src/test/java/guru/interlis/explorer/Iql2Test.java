package guru.interlis.explorer;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.xtf24.Xtf24Reader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static guru.interlis.explorer.IqlTest.fixture;
import static guru.interlis.explorer.IqlTest.plan;
import static org.junit.jupiter.api.Assertions.*;

class Iql2Test {
    @TempDir Path directory;

    private DuckDbStore open(TransferPlan plan, String file) throws Exception {
        var path = directory.resolve("example.duckdb");
        try (var store = DuckDbStore.open(path, plan);
             var input = Files.newInputStream(fixture(file));
             var reader = new Xtf24Reader(plan, input)) {
            store.importTransfer(reader, CancellationToken.none());
        }
        return DuckDbStore.openReadOnly(path, plan);
    }

    private static List<List<String>> rows(DuckDbStore store, String text) throws Exception {
        return new ExplorerQueries(store).execute(ExplorerQueries.Mode.IQL, text,
                new ExplorerQueries.Cancellation()).rows();
    }

    @Test
    void enforcesInterlisSpellingAndDecodesTextBeforeBinding() throws Exception {
        var plan = plan("Reference24");
        var query = Iql.compile(plan, """
                SELECT i->* FROM Reference24.Data.Item i !! comment
                WHERE NOT(i->required == "A\\"B\\\\C\\u00FC") AND #true
                """, 10);
        assertTrue(query.parameters().contains("A\"B\\Cü"));
        for (String condition : List.of("i.count > 1", "count = 1", "title == 'x'", "TRUE",
                "NOT count > 0", "#false -- old")) {
            var error = assertThrows(Iql.QueryException.class, () ->
                    Iql.compile(plan, "SELECT * FROM Item i WHERE " + condition, 10));
            assertEquals(Iql.Code.SYNTAX, error.code());
            assertFalse(error.corrections().isEmpty(), condition);
        }
    }

    @Test
    void contextualThisAndDefinedFollowTheSelectedOccurrence() throws Exception {
        var plan = plan("Reference24");
        try (var store = open(plan, "structures-and-link.xtf")) {
            assertEquals(List.of(List.of("i1", "true", "false", "true")), rows(store, """
                    SELECT TID(THIS), DEFINED(THIS->count), count == UNDEFINED, count <> UNDEFINED
                    FROM Item i EXPAND details AS d
                    WHERE d->label == "first" AND EXISTS(details AS e WHERE THIS->label == e->label)
                    """));
        }
        assertThrows(Iql.QueryException.class, () -> Iql.compile(plan, "SELECT count FROM Item AS THIS", 10));
    }

}
