package guru.interlis.validator.cli;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static guru.interlis.validator.cli.ValidationModelTest.run;
import static org.junit.jupiter.api.Assertions.*;

/** External functions are available in the ordinary CLI without a domain plugin. */
class LibraryFunctionsTest {
    @TempDir Path dir;

    @BeforeEach void library() throws Exception {
        Files.writeString(dir.resolve("Library.ili"), """
                INTERLIS 2.4;
                TYPE MODEL Math_V2_1 AT "https://example.org" VERSION "2025-05-05" =
                  FUNCTION add(a: NUMERIC; b: NUMERIC): NUMERIC;
                  FUNCTION mod(a: NUMERIC; b: NUMERIC): NUMERIC;
                  FUNCTION sum(path: TEXT): NUMERIC;
                  FUNCTION toNumeric(a: TEXT): NUMERIC;
                END Math_V2_1.
                TYPE MODEL Text_V2 AT "https://example.org" VERSION "2023-05-25" =
                  FUNCTION matches(value: TEXT; regex: TEXT): BOOLEAN;
                  FUNCTION substring(a: TEXT; b: NUMERIC; c: NUMERIC): TEXT;
                END Text_V2.
                MODEL Elements_V1_0 AT "https://example.org" VERSION "20251015" =
                  FUNCTION valuesN(s: TEXT): LIST OF NUMERIC;
                  FUNCTION valuesOfPath(s: TEXT): BAG OF TEXT;
                  FUNCTION existsInList(a: TEXT; b: BAG OF TEXT): BOOLEAN;
                  FUNCTION existsInListN(a: NUMERIC; b: BAG OF NUMERIC): BOOLEAN;
                  FUNCTION coalesceN(a: NUMERIC; b: NUMERIC): NUMERIC;
                  FUNCTION valuesOfPathAnyStructure(rows: BAG OF ANYSTRUCTURE; path: TEXT): BAG OF ANYSTRUCTURE;
                  FUNCTION concat(a: BAG OF ANYSTRUCTURE; b: BAG OF ANYSTRUCTURE): BAG OF ANYSTRUCTURE;
                END Elements_V1_0.
                TYPE MODEL ObjectPool_V1_0 AT "https://example.org" VERSION "2025-06-25" =
                  FUNCTION allObjects(ObjectClass: CLASS): BAG OF ANYSTRUCTURE;
                  FUNCTION filter(Objects: BAG OF ANYSTRUCTURE; Filter: TEXT): BAG OF ANYSTRUCTURE;
                END ObjectPool_V1_0.
                """);
        Files.writeString(dir.resolve("Data.ili"), """
                INTERLIS 2.4;
                MODEL Data AT "https://example.org" VERSION "1" =
                  TOPIC Survey =
                    STRUCTURE Detail = label: TEXT; END Detail;
                    CLASS Parent = total: 0..100 [INTERLIS.m]; END Parent;
                    CLASS Item =
                      amount: 0..100 [INTERLIS.m];
                      detail: Detail;
                    END Item;
                    ASSOCIATION Link =
                      parent -- {1} Parent;
                      items -- {0..*} Item;
                    END Link;
                  END Survey;
                END Data.
                """);
        Files.writeString(dir.resolve("data.xtf"), """
                <i:transfer xmlns:i="http://www.interlis.ch/xtf/2.4/INTERLIS" xmlns="http://www.interlis.ch/xtf/2.4/Data">
                  <i:headersection><i:models><i:model>Data</i:model></i:models><i:sender>test</i:sender></i:headersection>
                  <i:datasection><Survey i:bid="data">
                    <Parent i:tid="a"><total>14</total></Parent>
                    <Parent i:tid="b"><total>5</total></Parent>
                    <Parent i:tid="c"><total>0</total></Parent>
                    <Item i:tid="i"><amount>7</amount><detail><Detail><label>x</label></Detail></detail><parent i:ref="a"/></Item>
                    <Item i:tid="j"><amount>5</amount><parent i:ref="b"/></Item>
                    <Item i:tid="k"><amount>7</amount><detail><Detail><label>x</label></Detail></detail><parent i:ref="a"/></Item>
                  </Survey></i:datasection>
                </i:transfer>
                """);
    }

    private void checks(String rules) throws Exception {
        Files.writeString(dir.resolve("Checks.ili"), """
                INTERLIS 2.4;
                MODEL Checks AT "https://example.org" VERSION "1" =
                  IMPORTS Data, Elements_V1_0, Math_V2_1, Text_V2, ObjectPool_V1_0;
                  VIEW TOPIC Review =
                    DEPENDS ON Data.Survey;
                    VIEW Totals PROJECTION OF p~Data.Survey.Parent; =
                      ALL OF p;
                      %s
                    END Totals;
                  END Review;
                END Checks.
                """.formatted(rules));
    }

    @Test void listMembershipComparesNumbersExactly() throws Exception {
        checks("""
                MANDATORY CONSTRAINT Has: Elements_V1_0.existsInListN(1004,Elements_V1_0.valuesN("1004.0;1005"));
                MANDATORY CONSTRAINT Absent: NOT(Elements_V1_0.existsInListN(2,Elements_V1_0.valuesN("20;12")));
                """);
        assertChecked(2);
    }

    @Test void csvCompositeKeyIsExactAndRebuiltForEachSession() throws Exception {
        var model = dir.resolve("Data.ili");
        Files.writeString(model, Files.readString(model)
                .replace("END Parent;", "place: TEXT; END Parent;")
                .replace("END Survey;", """
                        CLASS Entry =
                          code: 0..100;
                          label: TEXT;
                          level: 0..9;
                        END Entry;
                        END Survey;
                        """));
        var data = dir.resolve("data.xtf");
        Files.writeString(data, Files.readString(data).replace("</total>", "</total><place>Été</place>"));
        checks("""
                MANDATORY CONSTRAINT Directory:
                  INTERLIS.elementCount(ObjectPool_V1_0.filter(ObjectPool_V1_0.allObjects(>Data.Survey.Entry),
                    "code == {total} AND level == 3 AND label == {place}")) == 1;
                """);
        Files.writeString(dir.resolve("checks.ini"), """
                [interlis.validator.datasource.places]
                format=csv
                class=Data.Survey.Entry
                source=file:places.csv
                delimiter=";"
                map.name=label
                """);
        var args = new String[]{"--config", "checks.ini", "--validation-model", "Checks",
                "--refdata", "datasource:places", "data.xtf"};
        var csv = dir.resolve("places.csv");
        var records = "level;code;name\n3;14;Été\n3;005.0;Été\n3;0;Été\n3;5;été\n2;5;Été\n";
        Files.writeString(csv, records);
        var report = run(dir, 0, args);
        assertEquals(6, report.get("objects").getAsInt());
        assertEquals("csv", report.getAsJsonArray("inputs").get(1).getAsJsonObject().get("format").getAsString());
        Files.writeString(csv, records + "3;5;Été\n");
        var duplicate = run(dir, 1, args);
        assertEquals(1, duplicate.get("violations").getAsInt());
        assertEquals("b", duplicate.getAsJsonArray("diagnostics").get(0).getAsJsonObject()
                .getAsJsonObject("location").get("tid").getAsString());
        Files.writeString(csv, "other\n5\n");
        run(dir, 2, args);
    }

    @Test void correlatedFilterRetainsDuplicatesAndUsesEachOuterValue() throws Exception {
        checks("""
                MANDATORY CONSTRAINT Lookup:
                    (total == 5) == (INTERLIS.elementCount(ObjectPool_V1_0.filter(
                        ObjectPool_V1_0.allObjects(>Data.Survey.Item), "amount=={total}")) == 1);
                MANDATORY CONSTRAINT FullMatch: Text_V2.matches("01", "[0-9]{2}")
                    AND NOT(Text_V2.matches("101", "[0-9]{2}"));
                """);
        assertChecked(2);
        var data = dir.resolve("data.xtf");
        Files.writeString(data, Files.readString(data).replace("<total>14", "<total>7"));
        assertChecked(2);
        checks("MANDATORY CONSTRAINT Invalid: Text_V2.matches(\"X\", \"[\");");
        run(dir, 5, "--validation-model", "Checks", "data.xtf");
    }

    @Test void sumsByOriginAndPreservesDuplicatesAndEmptyRoles() throws Exception {
        checks("""
                MANDATORY CONSTRAINT TotalMatches:
                  total == Elements_V1_0.coalesceN(Math_V2_1.sum("THIS->items->amount"), 0);
                MANDATORY CONSTRAINT CountDetails:
                  INTERLIS.elementCount(Elements_V1_0.concat(
                    Elements_V1_0.valuesOfPathAnyStructure(ObjectPool_V1_0.allObjects(>Data.Survey.Item), "detail"),
                    Elements_V1_0.valuesOfPathAnyStructure(ObjectPool_V1_0.allObjects(>Data.Survey.Item), "detail"))) == 4;
                """);
        assertChecked(2);
        var partial = run(dir, 5, "--partial", "--validation-model", "Checks", "data.xtf");
        assertEquals(0, partial.get("violations").getAsInt());
        assertTrue(partial.getAsJsonArray("unchecked").toString().contains("TotalMatches"));
        var file = dir.resolve("data.xtf");
        Files.writeString(file, Files.readString(file).replace("<total>5", "<total>6"));
        var report = run(dir, 1, "--validation-model", "Checks", "data.xtf");
        assertEquals(1, report.get("violations").getAsInt());
        assertEquals("b", report.getAsJsonArray("diagnostics").get(0).getAsJsonObject()
                .getAsJsonObject("location").get("tid").getAsString());
    }

    @Test void decimalsOffsetsAndUndefinedDefaults() throws Exception {
        checks("""
                MANDATORY CONSTRAINT Exact: Math_V2_1.add(0.1, 0.2) == 0.3;
                MANDATORY CONSTRAINT Digits:
                    Math_V2_1.toNumeric(Text_V2.substring("AB9007199254740993x", 2, 18)) == 9007199254740993;
                MANDATORY CONSTRAINT Tail: Text_V2.substring("test", 1, UNDEFINED) == "est";
                MANDATORY CONSTRAINT Zero: Elements_V1_0.coalesceN(Math_V2_1.mod(13, 0), 9) == 9;
                MANDATORY CONSTRAINT Negative: Math_V2_1.mod(-8, 5) == 2;
                MANDATORY CONSTRAINT Bounds: NOT(DEFINED(Text_V2.substring("ab", 2, 3)));
                MANDATORY CONSTRAINT BadNumber: NOT(DEFINED(Math_V2_1.toNumeric("abc")));
                """);
        assertChecked(7);
    }

    @Test void invalidPathNeverBecomesAZeroSum() throws Exception {
        checks("""
                MANDATORY CONSTRAINT NoGuess:
                  Elements_V1_0.coalesceN(Math_V2_1.sum("THIS->items->unknown"), 0) == 0;
                """);
        var report = run(dir, 5, "--validation-model", "Checks", "data.xtf");
        assertEquals(0, report.get("violations").getAsInt());
        assertEquals("UNSUPPORTED_VALUE", report.getAsJsonArray("viewConstraints").get(0)
                .getAsJsonObject().get("status").getAsString());
    }

    private void assertChecked(int rules) {
        var report = run(dir, 0, "--validation-model", "Checks", "data.xtf");
        assertEquals(rules, report.getAsJsonArray("viewConstraints").size());
        for (var row : report.getAsJsonArray("viewConstraints")) {
            assertEquals("CHECKED", row.getAsJsonObject().get("status").getAsString(), row::toString);
            assertEquals(3, row.getAsJsonObject().get("occurrences").getAsInt());
        }
    }
}
