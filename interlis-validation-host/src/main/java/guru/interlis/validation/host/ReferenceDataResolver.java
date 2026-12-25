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
        var selected = selectSources(mapping, index, scope, topics, token);
        if (!selected.names().isEmpty()) throw new IllegalArgumentException("Named sources require selectSources()");
        return selected.local();
    }

    /** Ordered local XTF selections and names resolved from the active INI. */
    public record Sources(Selection local, List<String> names) {
        public Sources { names = List.copyOf(names); }
        public boolean matched() { return local.matched() || !names.isEmpty(); }
    }

    public static Sources selectSources(ReferenceDataMapping mapping, DatasetIndex index, Optional<String> scope,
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
        var names = new ArrayList<String>();
        for (var ref : references) {
            token.throwIfCancellationRequested();
            if (ref.startsWith("datasource:")) names.add(ref.substring(11));
            else files.addAll(LocalSources.resolve(index, ref, DatasetIndex.Format.XTF));
        }
        return new Sources(new Selection(List.copyOf(observed), unmatched, List.copyOf(files)), names);
    }
}
