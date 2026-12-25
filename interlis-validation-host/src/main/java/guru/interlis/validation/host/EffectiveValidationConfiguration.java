package guru.interlis.validation.host;

import guru.interlis.repository.DatasetIndex;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Immutable resolved configuration. Lists retain declaration order and origins, including CLI overrides. */
public final class EffectiveValidationConfiguration {
    /** Normalized assignment, with a one-based line number (zero for CLI and defaults). */
    public record Assignment(String key, String value, String source, int line) {
        IllegalArgumentException error(String problem) {
            return new IllegalArgumentException(source + ":" + line + " " + key + ": " + problem);
        }
    }

    private final Map<String,List<Assignment>> settings;
    private final List<Assignment> history;
    private final List<Path> files;
    private final DatasetIndex index;
    private final Map<String,CsvSource> csvSources;

    /** Named CSV sources, in declaration order. No network access. */
    public Map<String,CsvSource> csvSources() { return csvSources; }

    public CsvSource csvSource(String name) {
        var source = csvSources.get(name);
        if (source == null) throw new IllegalArgumentException("Unknown datasource:" + name);
        return source;
    }

    public List<String> directSources() {
        return values("refdata").stream().filter(v -> v.startsWith("datasource:")).map(v -> v.substring(11)).toList();
    }

    EffectiveValidationConfiguration(Map<String,List<Assignment>> settings, List<Assignment> history,
                                     Collection<Path> files, DatasetIndex index) {
        var copy = new LinkedHashMap<String,List<Assignment>>();
        settings.forEach((key, values) -> copy.put(key, List.copyOf(values)));
        this.settings = Collections.unmodifiableMap(copy);
        this.history = List.copyOf(history);
        this.files = List.copyOf(files);
        this.index = index;
        this.csvSources = CsvSource.parse(this);
    }

    /** Effective settings keyed by normalized option or condition. */
    public Map<String,List<Assignment>> settings() { return settings; }
    /** Includes overridden values and include edges, in application order. */
    public List<Assignment> history() { return history; }
    /** INI file identities, in first visit order. */
    public List<Path> files() { return files; }
    /** Local catalogue snapshot shared with the reference selector. */
    public DatasetIndex index() { return index; }
    public List<String> values(String key) {
        return settings.getOrDefault(key, List.of()).stream().map(Assignment::value).toList();
    }
    public Optional<String> scope() { return values("scope").stream().findFirst(); }
    public String language() { return values("language").getFirst(); }

    /** Global checks plus conditions for the chosen primary model names, without duplicates. */
    public List<String> validationModels(Collection<String> primary) {
        var names = new LinkedHashSet<>(values("additionalModels"));
        for (var model : primary) names.addAll(values("model." + model));
        return List.copyOf(names);
    }

    /** Resolves refmapping or refdata into canonical local files, retaining the first occurrence. */
    public List<Path> paths(String key) throws IOException {
        var files = new LinkedHashSet<Path>();
        for (var entry : settings.getOrDefault(key, List.of())) {
            try {
                if (key.equals("refdata") && entry.value().startsWith("datasource:")) continue;
                files.addAll(LocalSources.resolve(index, entry.value(), DatasetIndex.Format.XTF));
            } catch (IllegalArgumentException invalid) {
                throw entry.error(invalid.getMessage());
            }
        }
        return List.copyOf(files);
    }
}
