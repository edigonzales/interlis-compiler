package guru.interlis.explorer;

import guru.interlis.transfer.TransferPlan;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.util.Map;
import java.util.List;

import static guru.interlis.explorer.IqlTest.*;
import static org.junit.jupiter.api.Assertions.*;

class IqlCatalogTest {
    private static final CancellationToken RUN = CancellationToken.none();
    @TempDir Path directory;

    private DuckDbStore emptyStore(TransferPlan plan) throws Exception {
        Path path = directory.resolve("catalog.duckdb");
        String xml = Files.readString(fixture("simple.xtf")).replaceAll("(?s)<Parent .*?</Item>", "");
        try (var store = DuckDbStore.open(path, plan);
             var reader = new guru.interlis.xtf24.Xtf24Reader(plan, new java.io.ByteArrayInputStream(
                     xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)))) {
            store.importTransfer(reader, RUN);
        }
        return DuckDbStore.openReadOnly(path, plan);
    }

    private static List<List<String>> preview(DuckDbStore store, String query) throws Exception {
        return new ExplorerQueries(store).execute(ExplorerQueries.Mode.IQL, query, new ExplorerQueries.Cancellation()).rows();
    }

    @Test
    void listsThePlanOfAnEmptyStoreWithTypedColumnsAndHostLimits() throws Exception {
        var plan = topics();
        try (var store = emptyStore(plan)) {
            try (var result = store.query("SHOW MODELS;", QueryOptions.defaults(), RUN)) {
                assertEquals(List.of("name", "language_version", "model_version", "is_root", "topic_count", "class_count"),
                        result.columns().stream().map(QueryCursor.Column::label).toList());
                assertTrue(result.next());
                assertEquals("Reference24", result.getString(0));
                assertEquals("2.4", result.getString(1));
                assertTrue(result.getBoolean(3));
                assertEquals(BigDecimal.TWO, result.getDecimal(4));
                assertEquals(new BigDecimal("3"), result.getDecimal(5));
                assertTrue(result.occurrence().isEmpty());
                assertTrue(result.occurrence(0).isEmpty());
                assertTrue(result.sourceValue(0).isEmpty());
                assertFalse(result.next());
                assertFalse(result.truncated());
            }
            try (var rows = store.query("SHOW CLASSES", new QueryOptions(1, 60, Map.of()), RUN)) {
                assertTrue(rows.next());
                assertEquals(QueryCursor.State.NULL, rows.state(5));
                assertFalse(rows.next());
                assertTrue(rows.truncated());
            }
            try (var rows = store.query("SHOW VIEWS", QueryOptions.defaults(), RUN)) {
                assertEquals(QueryCursor.Kind.BOOLEAN, rows.columns().get(4).kind());
                assertFalse(rows.next());
                assertFalse(rows.truncated());
            }
            assertEquals("Item", preview(store, "USING Reference24.More SHOW CLASSES").getFirst().getFirst());
            assertEquals(1, preview(store, "USING Reference24.Data SHOW TOPICS").size());
            assertEquals("Link", preview(store, "SHOW ASSOCIATIONS").getFirst().getFirst());
            assertEquals("Detail", preview(store, "SHOW STRUCTURES").getFirst().getFirst());
            assertTrue(preview(store, "USING Reference24.Data SHOW STRUCTURES").isEmpty());
            assertEquals("P", preview(store, "SHOW DOMAINS").getFirst().getFirst());
            var checks = new java.util.concurrent.atomic.AtomicInteger();
            assertThrows(OperationCancelledException.class, () -> store.query("SHOW CLASSES",
                    QueryOptions.defaults(), () -> checks.incrementAndGet() > 2));
            assertEquals(3, preview(store, "SHOW CLASSES").size());
        }
        assertEquals(Iql.Code.PARAMETER, assertThrows(Iql.QueryException.class,
                () -> Iql.compile(plan, "SHOW CLASSES", 5, Map.of("extra", 2))).code());
        assertEquals(List.of("CLASSES"), completionTexts(plan, "USING Reference24 SHOW cl|"));
        assertTrue(completionTexts(plan, "|").containsAll(List.of("USING", "SELECT", "SHOW")));
        for (String text : List.of("SHOW", "SHOW TABLES", "SHOW CLASSES; SELECT * FROM Item", "SHOW MODELS LIMIT 1")) {
            assertEquals(Iql.Code.SYNTAX, assertThrows(Iql.QueryException.class, () -> Iql.compile(plan, text, 5)).code());
        }
    }

    @Test
    void reportsKnownViewsEvenWhenTheirDerivationsCannotBeQueried() throws Exception {
        var plan = plan("Reference24", Files.readString(fixture("Reference24.ili")).replace("  END Data;", """
                    VIEW Selected PROJECTION OF i~Item; = amount := i->count; END Selected;
                    VIEW Calculated PROJECTION OF i~Item; = doubled := i->count + i->count; END Calculated;
                  END Data;"""));
        try (var store = emptyStore(plan);
             var rows = store.query("USING Reference24.Data SHOW VIEWS", QueryOptions.defaults(), RUN)) {
            assertTrue(rows.next());
            assertEquals("Calculated", rows.getString(0));
            assertEquals("PROJECTION", rows.getString(2));
            assertEquals("Reference24.Data.Item", rows.getString(3));
            assertFalse(rows.getBoolean(4));
            assertNull(rows.getDecimal(5));
            assertTrue(rows.next());
            assertEquals("Selected", rows.getString(0));
            assertTrue(rows.getBoolean(4));
            assertEquals(BigDecimal.ONE, rows.getDecimal(5));
            Iql.compile(plan, "SELECT * FROM " + rows.getString(1), 5);
            assertFalse(rows.next());
        }
    }

    private static TransferPlan topics() throws Exception {
        return plan("Reference24", Files.readString(fixture("Reference24.ili"))
                .replace("END Reference24.", """
                        TOPIC More =
                          CLASS Item = tag : TEXT; END Item;
                        END More;
                        END Reference24."""));
    }

    @Test
    void scopesOnlyShortNamesToTheStatementAndKeepsRoleNavigation() throws Exception {
        var plan = topics();
        var expected = Iql.compile(plan, "SELECT count FROM ONLY Reference24.Data.Item", 5);
        assertEquals(expected, Iql.compile(plan, "USING Reference24.Data SELECT count FROM ONLY Item", 5));
        assertEquals(expected, Iql.compile(plan, "USING Reference24.More SELECT count FROM ONLY Reference24.Data.Item", 5));
        var relation = "SELECT l.note FROM Parent p EXPAND p.items AS i VIA Link AS l WHERE i IS OF Item";
        assertEquals(Iql.compile(plan, relation.replace("OF Item", "OF Reference24.Data.Item"), 5),
                Iql.compile(plan, "USING Reference24.Data " + relation, 5));
        for (var prefix : List.of("", "USING Reference24 ")) {
            var error = assertThrows(Iql.QueryException.class, () -> Iql.compile(plan, prefix + "SELECT * FROM Item", 5));
            assertEquals(Iql.Code.BINDING, error.code());
            assertEquals(2, error.corrections().size());
        }
        assertEquals(List.of("USING Reference24.More SELECT * FROM Reference24.Data.Parent"),
                corrected(plan, "USING Reference24.More SELECT * FROM Parent"));
        assertThrows(Iql.QueryException.class, () -> Iql.compile(plan,
                "USING Reference24.More SELECT l.note FROM Reference24.Data.Parent p EXPAND p.items AS i VIA Link AS l", 5));
    }

    @Test
    void completesAndCorrectsTheContextAndNamesInsideIt() throws Exception {
        var plan = topics();
        assertEquals(List.of("Reference24"), completionTexts(plan, "USING Ref|"));
        assertTrue(completionTexts(plan, "USING Reference24.|").containsAll(List.of("Data", "More")));
        assertTrue(completionTexts(plan, "USING Reference24.More SELECT i.| FROM Item i").contains("tag"));
        assertFalse(completionTexts(plan, "USING Reference24.More SELECT * FROM |").contains("Parent"));
        assertTrue(completionTexts(plan, "USING Reference24.More SELECT * FROM Reference24.Data.|").contains("Parent"));
        assertEquals(List.of("USING /* 🌍 */ Reference24.Data SELECT * FROM Item"),
                corrected(plan, "USING /* 🌍 */ Refernece24.Data SELECT * FROM Item"));
        assertEquals(List.of("USING Reference24.Data SELECT * FROM Item"),
                corrected(plan, "USING Reference24.Dtaa SELECT * FROM Item"));
        for (var input : List.of("USING", "USING Reference24.Data.Item SELECT * FROM Item",
                "USING Reference24 USING Reference24 SELECT * FROM Item", "USING Reference24; SELECT * FROM Item")) {
            assertEquals(Iql.Code.SYNTAX, assertThrows(Iql.QueryException.class,
                    () -> Iql.compile(plan, input, 5)).code());
        }
    }
}
