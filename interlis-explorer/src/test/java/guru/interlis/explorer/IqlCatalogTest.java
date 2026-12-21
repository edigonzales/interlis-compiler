package guru.interlis.explorer;

import guru.interlis.transfer.TransferPlan;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static guru.interlis.explorer.IqlTest.*;
import static org.junit.jupiter.api.Assertions.*;

class IqlCatalogTest {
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
