package guru.interlis.explorer;

import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.xtf24.Xtf24Reader;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static guru.interlis.explorer.IqlTest.*;
import static org.junit.jupiter.api.Assertions.*;

class IqlCatalogTest {
    private static final CancellationToken RUN = CancellationToken.none();
    @TempDir Path directory;

    private DuckDbStore emptyStore(TransferPlan plan) throws Exception {
        return openStore(plan, Files.readString(fixture("simple.xtf")).replaceAll("(?s)<Parent .*?</Item>", ""));
    }

    private DuckDbStore openStore(TransferPlan plan, String xml) throws Exception {
        Path path = directory.resolve("catalog.duckdb");
        try (var store = DuckDbStore.open(path, plan);
             var reader = new Xtf24Reader(plan, new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))) {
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

    @Test
    void describesEffectiveSlotsAndNavigatesTheirModelTypesWithoutData() throws Exception {
        var plan = plan("Reference24", Files.readString(fixture("Reference24.ili")).replace("  END Data;", """
                    CLASS Special EXTENDS Item =
                      area : 0.00..100.00 [INTERLIS.m];
                      labels : BAG {0..*} OF Detail;
                    END Special;
                    VIEW Selected PROJECTION OF i~Item; = amount := i->count; END Selected;
                  END Data;"""));
        try (var store = emptyStore(plan);
             var star = store.query("SELECT * FROM Special", QueryOptions.defaults(), RUN)) {
            var description = preview(store, "DESCRIBE Special");
            assertEquals(star.columns().stream().map(QueryCursor.Column::label).toList(),
                    description.stream().filter(r -> r.get(1).equals("ATTRIBUTE")).map(List::getFirst).toList());
            assertEquals(List.of("required", "ATTRIBUTE", "TEXT*3", "1", "true"),
                    description.getFirst().subList(0, 5));
            assertEquals("Reference24.Data.Item", description.getFirst().get(7));
            assertEquals("true", description.getFirst().get(8));
            assertTrue(description.stream().anyMatch(r -> r.getFirst().equals("parent") && r.get(8).equals("true")));
            assertEquals("0..2", description.get(1).get(3));
            assertEquals("true", description.get(1).get(9));
            var area = preview(store, "DESCRIBE Reference24.Data.Special.area").getFirst();
            assertEquals("INTERLIS.m", area.get(5));
            assertEquals("NUMERIC 0.00..100.00 [INTERLIS.m]", area.get(2));
            assertEquals("false", area.get(8));
            assertEquals(preview(store, "DESCRIBE Detail"), preview(store, "DESCRIBE Special.labels"));
            assertEquals(preview(store, "DESCRIBE Detail"), preview(store, "DESCRIBE Parent.items.details"));
            assertEquals("amount", preview(store, "DESCRIBE Selected").getFirst().getFirst());
            assertEquals(preview(store, "DESCRIBE Parent.title"), preview(store, "DESCRIBE Item.parent.title"));
        }
        assertEquals(List.of("DESCRIBE Special.labels"), corrected(plan, "DESCRIBE Special.labes"));
        assertEquals(List.of("DESCRIBE Parent"), corrected(plan, "DESCRIBE Parnt"));
        assertEquals(List.of("DESCRIBE Reference24.Data.Parent"),
                corrected(plan, "DESCRIBE Reference24.Data.Parnt"));
        assertEquals(List.of("label"), completionTexts(plan, "DESCRIBE Parent.items.details.|"));
        assertTrue(completionTexts(plan, "DESCRIBE Parent.|").containsAll(List.of("title", "items")));
        assertTrue(completionTexts(plan, "SHOW RELATIONSHIPS |").contains("Detail"));
        for (var bad : List.of("DESCRIBE Item.details[1]", "DESCRIBE Item.details[label = 'x']",
                "DESCRIBE Item.count.name", "SHOW RELATIONSHIPS Item.count", "SHOW DESCRIBE Item")) {
            assertThrows(Iql.QueryException.class, () -> Iql.compile(plan, bad, 10));
        }
    }

    @Test
    void distinguishesNavigableRolesFromConcreteAssociationParticipants() throws Exception {
        var plan = plan("RelationsDemo", Files.readString(fixture("RelationsDemo.ili"))
                .replace("subject --", "subject (ORDERED) --"));
        try (var store = openStore(plan, Files.readString(fixture("relations-demo.xtf")))) {
            var roles = preview(store, "SHOW RELATIONSHIPS Parent");
            var subject = roles.stream().filter(r -> r.getFirst().equals("subject")).findFirst().orElseThrow();
            assertEquals(List.of("subject", "ROLE", "RelationsDemo.Data.Item", "RelationsDemo.Data.Review",
                    "reviewer", "0..*", "true", "true", "false", "false", "true"), subject);
            var items = roles.stream().filter(r -> r.getFirst().equals("items")).findFirst().orElseThrow();
            assertEquals("true", items.get(8));
            for (var role : roles) {
                Iql.compile(plan, "SELECT ELEMENT_COUNT(p." + role.getFirst() + ") FROM Parent p", 5);
            }
            assertEquals(preview(store, "DESCRIBE Item"), preview(store, "DESCRIBE Parent.subject"));
            var ends = preview(store, "SHOW RELATIONSHIPS Review");
            assertEquals(2, ends.size());
            assertTrue(ends.stream().allMatch(r -> r.get(5).equals("0..*") && r.get(6).equals("false")));
            assertEquals(List.of("subject", "reviewer", "remark"), preview(store, "DESCRIBE Review")
                    .stream().map(List::getFirst).toList());
            var ref = preview(store, "SHOW RELATIONSHIPS Item.details").getFirst();
            assertEquals(List.of("owner", "REFERENCE", "RelationsDemo.Data.Parent"), ref.subList(0, 3));
            assertEquals("true", ref.get(10));
        }
    }

    @Test
    void keepsExternalUnrestrictedReferencesVisibleWithoutInventingATarget() throws Exception {
        var plan = plan("RelationsDemo", Files.readString(fixture("RelationsDemo.ili"))
                .replace("REFERENCE TO Parent", "REFERENCE TO (EXTERNAL) ANYCLASS"));
        try (var store = openStore(plan, Files.readString(fixture("relations-demo.xtf")));
             var ref = store.query("SHOW RELATIONSHIPS Detail", QueryOptions.defaults(), RUN)) {
            assertTrue(ref.next());
            assertNull(ref.getString(2));
            assertNull(ref.getBoolean(8));
            assertTrue(ref.getBoolean(9));
            assertFalse(ref.getBoolean(10));
            assertEquals("REFERENCE TO ANYCLASS", preview(store, "DESCRIBE Detail.owner").getFirst().get(2));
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
