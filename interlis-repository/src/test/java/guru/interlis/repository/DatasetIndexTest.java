package guru.interlis.repository;

import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static guru.interlis.repository.DatasetIndex.Format.*;
import static org.junit.jupiter.api.Assertions.*;

class DatasetIndexTest {
    @TempDir Path root;

    private DatasetIndex catalogue(String entries) throws Exception {
        return catalogue("2022-10-10", entries);
    }

    private DatasetIndex catalogue(String edition, String entries) throws Exception {
        Files.writeString(root.resolve("ilidata.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3">
                  <HEADERSECTION VERSION="2.3" SENDER="test"><MODELS>
                    <MODEL NAME="DatasetIdx16" VERSION="%s" URI="mailto:ce@eisenhutinformatik.ch"/>
                  </MODELS></HEADERSECTION>
                  <DATASECTION><DatasetIdx16.DataIndex BID="b1">
                  %s
                  </DatasetIdx16.DataIndex></DATASECTION>
                </TRANSFER>
                """.formatted(edition, entries));
        return new DatasetIndex(List.of(root, root.resolve(".")), CancellationToken.none());
    }

    private String version(String version, String previous, String... paths) {
        var files = new StringBuilder();
        for (var path : paths)
            files.append("<DatasetIdx16.File><path>").append(path).append("</path></DatasetIdx16.File>");
        return """
                <DatasetIdx16.DataIndex.DatasetMetadata TID="v%s">
                  <id>official</id><version>%s</version>%s
                  <owner>https://example.org</owner>
                  <files><DatasetIdx16.DataFile><fileFormat>application/interlis+xml;version=2.4</fileFormat>
                  <file>%s</file></DatasetIdx16.DataFile></files>
                  <baskets><DatasetIdx16.DataIndex.BasketMetadata><id>published</id>
                    <version>1</version><owner>https://example.org</owner><localId>private</localId>
                  </DatasetIdx16.DataIndex.BasketMetadata></baskets>
                </DatasetIdx16.DataIndex.DatasetMetadata>
                """.formatted(version, version, previous.isEmpty() ? "" : "<precursorVersion>" + previous + "</precursorVersion>", files);
    }

    @Test void cachedCatalogueUsesOriginalDirectoryAndPreservesMetadata() throws Exception {
        var uri = java.net.URI.create("https://example.org/repo/ilidata.xml");
        var cached = java.util.Map.of(uri, root.resolve("ilidata.xml"));
        catalogue(version("2", "1", "x/a.xtf", "b.xtf") + version("1", "", "old.xtf"));
        var index = new DatasetIndex(List.of(), cached, CancellationToken.none());
        assertEquals(List.of(new DatasetIndex.Resource("official", "2", uri.resolve("x/a.xtf")),
                new DatasetIndex.Resource("official", "2", uri.resolve("b.xtf"))), index.resources("published", XTF));
        for (String path : List.of("../x", "//other/x", "https://example.org/a", "%2e%2e/x", "/x", "a%2fb")) {
            catalogue(version("1", "", path));
            var invalid = new DatasetIndex(List.of(), cached, CancellationToken.none());
            assertThrows(IllegalArgumentException.class, () -> invalid.resources("official", XTF), path);
        }
    }

    @Test void currentVersionUsesThePredecessorChainAndPreservesFileOrderForBothIdentifiers() throws Exception {
        var a = Files.createFile(root.resolve("a.xtf")).toRealPath();
        var b = Files.createFile(root.resolve("b.xtf")).toRealPath();
        var index = catalogue(version("10", "9", "b.xtf", "a.xtf") + version("9", "", "old.xtf"));
        assertEquals(1, index.sources().size());
        assertEquals(List.of(b,a), index.resolve("official", XTF));
        assertEquals(List.of(b,a), index.resolve("published", XTF));
        assertThrows(IllegalArgumentException.class, () -> index.resolve("private", XTF));
        assertThrows(IllegalArgumentException.class, () -> index.resolve("official", INI));
    }

    @Test void singleFileSelectionUsesTheMediaTypeAndRejectsMultipartData() throws Exception {
        var file = Files.createFile(root.resolve("table.csv")).toRealPath();
        var csv = catalogue(version("1", "", "table.csv")
                .replace("application/interlis+xml;version=2.4", "Text/CSV;charset=UTF-8"));
        assertEquals(file, csv.resolveSingleFile("published", "text/csv"));
        assertThrows(IllegalArgumentException.class, () -> csv.resolve("official", XTF));
        var multiple = catalogue(version("1", "", "one.xtf", "two.xtf"));
        assertThrows(IllegalArgumentException.class, () -> multiple.resolveSingleFile("official", "application/interlis+xml"));
    }

    @Test void rejectsForksCyclesAndRepositoryEscapes() throws Exception {
        for (var dataset : List.of(version("a", "b", "a.xtf") + version("b", "a", "b.xtf"),
                version("a", "", "a.xtf") + version("b", "a", "b.xtf") + version("c", "a", "c.xtf"),
                version("a", "", "../outside.xtf"), version("a", "", "%2e%2e/outside.xtf"),
                version("a", "", "https://example.org/a.xtf"))) {
            var index = catalogue(dataset);
            assertThrows(IllegalArgumentException.class, () -> index.resolve("official", XTF));
        }
    }

    @Test void sharesOnlyPreparedBindingsAcrossCataloguesOfTheSameEdition() throws Exception {
        var token = CancellationToken.none();
        var a = Files.createFile(root.resolve("a.xtf")).toRealPath();
        var b = Files.createFile(root.resolve("b.xtf")).toRealPath();
        var first = catalogue("2018-11-21", version("1", "", "a.xtf"));
        var plan = DatasetIndexPlan.forVersion("2018-11-21", token);
        var second = catalogue("2018-11-21", version("1", "", "b.xtf"));
        assertSame(plan, DatasetIndexPlan.forVersion("2018-11-21", token));
        assertThrows(OperationCancelledException.class, () -> DatasetIndexPlan.forVersion("2018-11-21", () -> true));
        assertNotSame(plan.transfer(), DatasetIndexPlan.forVersion("2022-10-10", token).transfer());
        assertEquals(List.of(a), first.resolve("official", XTF));
        assertEquals(List.of(b), second.resolve("official", XTF));
        var wrong = assertThrows(IllegalArgumentException.class, () -> catalogue("unknown", ""));
        assertTrue(wrong.getMessage().contains("DatasetIdx16 version unknown"));
        assertTrue(wrong.getMessage().contains("ilidata.xml"));
    }

    @Test void onlyDatasetMetadataPublishesDatasetsAndOnlyGlobalBasketIdsAreAliases() throws Exception {
        var ini = Files.createFile(root.resolve("config.ini")).toRealPath();
        var dataset = version("1", "", "config.ini").replace("application/interlis+xml", "Text/Plain")
                .replace("<id>published</id>", "");
        var index = catalogue("""
                <DatasetIdx16.DataIndex.Metadata TID="meta">
                  <id>official</id><version>1</version><owner>https://example.org</owner>
                </DatasetIdx16.DataIndex.Metadata>
                """ + dataset);
        assertEquals(List.of(ini), index.resolve("official", INI));
        assertThrows(IllegalArgumentException.class, () -> index.resolve("private", INI));
    }

    @Test void malformedOrAmbiguousWireDataNeverProducesAnIndex() throws Exception {
        var original = version("1", "", "a.xtf");
        for (var entries : List.of(original.replace("<id>official</id>", ""),
                original.replace("<version>1</version>", ""),
                original.replace("<file>", "<unknown/><file>"),
                original.replace("<file>", "<fileFormat>other</fileFormat><file>"),
                original + original, original.replace("</path>", "</path><unexpected/>"))) {
            var failure = assertThrows(IllegalArgumentException.class, () -> catalogue(entries));
            assertTrue(failure.getMessage().contains("ilidata.xml"), failure.getMessage());
        }
        Files.writeString(root.resolve("ilidata.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3">
                  <DATASECTION><DatasetIdx16.DataIndex BID="b1"/></DATASECTION>
                </TRANSFER>
                """);
        assertThrows(IllegalArgumentException.class, () -> new DatasetIndex(List.of(root), CancellationToken.none()));
    }

    @Test void externalEntitiesAreForbidden() throws Exception {
        Files.writeString(root.resolve("ilidata.xml"), "<!DOCTYPE X SYSTEM 'file:///absent'><X/>");
        assertThrows(IllegalArgumentException.class, () -> new DatasetIndex(List.of(root), CancellationToken.none()));
    }
}
