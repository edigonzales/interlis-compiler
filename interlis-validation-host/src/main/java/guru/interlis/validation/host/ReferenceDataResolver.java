package guru.interlis.validation.host;

import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.DatasetIndex;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Resolves the union of matching entries after the last primary basket, never recursively. */
public final class ReferenceDataResolver {
    private ReferenceDataResolver() { }

    /** Observed topic names, unmatched topics and distinct mapped files in first-match order. */
    public record Selection(List<String> topics, List<String> unmatched, List<Path> files) {
        public Selection {
            topics = List.copyOf(topics);
            unmatched = List.copyOf(unmatched);
            files = List.copyOf(files);
        }
        public boolean matched() { return !files.isEmpty(); }
    }

    /** Exact case-sensitive text comparison. Scope-only entries require at least one observed topic. */
    public static Selection select(ReferenceDataMapping mapping, DatasetIndex index, Optional<String> scope,
                                   Collection<String> topics, CancellationToken token) throws IOException {
        var observed = new LinkedHashSet<>(topics);
        var unmatched = new ArrayList<String>();
        var references = new LinkedHashSet<String>();
        var common = scope.map(s -> mapping.matches(s, null)).orElse(List.of());
        boolean addedCommon = false;
        for (var topic : observed) {
            token.throwIfCancellationRequested();
            var specific = scope.map(s -> mapping.matches(s, topic)).orElse(List.of());
            var general = mapping.matches(null, topic);
            if (specific.isEmpty() && general.isEmpty() && common.isEmpty()) unmatched.add(topic);
            references.addAll(specific);
            if (!addedCommon) references.addAll(common);
            addedCommon = true;
            references.addAll(general);
        }
        var files = new LinkedHashSet<Path>();
        for (var ref : references) {
            token.throwIfCancellationRequested();
            files.addAll(LocalSources.resolve(index, ref, DatasetIndex.Format.XTF));
        }
        return new Selection(List.copyOf(observed), unmatched, List.copyOf(files));
    }
}
