package guru.interlis.repository;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RepositoryIndexSelectionTest {
    private final RepositoryBase base = new RepositoryBase(URI.create("https://example.org/models/"));

    private RepositoryModelMetadata entry(String file, String schema, String version, String predecessor, boolean browse) {
        return new RepositoryModelMetadata("Survey", schema, base.uri().resolve(file), version,
                Optional.ofNullable(predecessor), Optional.empty(), browse);
    }

    @Test void followsTheFirstSuccessorWithinOneLanguageAndAllowsHistoricalRequests() {
        var old = entry("old.ili", "ili2_3", "B", null, false);
        var next = entry("new.ili", "ili2_3", "A", "B", false);
        var other = entry("other.ili", "ili2_4", "B", null, false);
        var index = new RepositoryIndex(base, List.of(other, next, old,
                entry("preview.ili", "ili2_3", "C", "A", true),
                entry("fork.ili", "ili2_3", "D", "B", false)));
        assertEquals(List.of(next), index.select("Survey", "ili2_3", Optional.empty()));
        assertEquals(List.of(old), index.select("Survey", "ili2_3", Optional.of("B")));
        assertEquals(List.of(other), index.select("Survey", "ili2_4", Optional.of("B")));
        assertEquals(List.of(), index.select("Survey", "ili2_3", Optional.of("C")));
    }

    @Test void preservesDistinctAmbiguousCandidatesAndDoesNotInventMissingPredecessors() {
        var a = entry("a.ili", "ili2_4", "2", "1", false);
        var b = entry("b.ili", "ili2_4", "2", "1", false);
        var index = new RepositoryIndex(base, List.of(a, a, b));
        assertEquals(List.of(), index.select("Survey", "ili2_4", Optional.empty()));
        assertEquals(List.of(a,b), index.select("Survey", "ili2_4", Optional.of("2")));
    }
}
