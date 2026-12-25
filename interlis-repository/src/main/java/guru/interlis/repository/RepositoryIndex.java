package guru.interlis.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;

import static guru.interlis.repository.RepositorySearchStep.Kind.*;

/**
 * Immutable repository index with safely resolved model locations.
 *
 * @param base repository base
 * @param models model entries in document order
 */
public record RepositoryIndex(RepositoryBase base, List<RepositoryModelMetadata> models) {
    /** Creates a validated instance. */
    public RepositoryIndex {
        Objects.requireNonNull(base, "base");
        models = List.copyOf(Objects.requireNonNull(models, "models"));
    }

    /**
     * Selects within this index using the repository search rules, without I/O.
     * All arguments are required. Schema names are index literals such as ili2_4.
     * An empty version follows the first predecessor chain in document order.
     * An exact version may select a historical entry. Distinct matches then indicate
     * ambiguity. The immutable result retains document order and excludes browse-only entries.
     */
    public List<RepositoryModelMetadata> select(String model, String schema, Optional<String> version) {
        return select(model, schema, version, Optional.empty(), () -> {}, (kind, detail) -> {});
    }

    List<RepositoryModelMetadata> select(String model, String schema, Optional<String> version,
            Optional<String> hint, Runnable tick, BiConsumer<RepositorySearchStep.Kind, String> note) {
        Objects.requireNonNull(model);
        Objects.requireNonNull(schema);
        Objects.requireNonNull(version);
        var matching = new ArrayList<RepositoryModelMetadata>();
        for (var entry : models) {
            tick.run();
            if (entry.name().equals(model) && entry.schemaLanguage().equals(schema) && !entry.browseOnly()
                    && version.filter(v -> !v.equals(entry.version())).isEmpty()
                    && hint.filter(id -> !id.equals(entry.location().toString())).isEmpty()) {
                matching.add(entry);
            }
        }
        if (version.isPresent()) return matching.stream().distinct().toList();
        if (matching.isEmpty()) return List.of();
        RepositoryModelMetadata first = null;
        for (var it = matching.iterator(); it.hasNext();) {
            tick.run();
            var entry = it.next();
            if (entry.precursorVersion().isPresent()) continue;
            if (first == null) first = entry;
            else note.accept(DUPLICATE_ROOT, entry.version());
            it.remove();
        }
        if (first == null) {
            note.accept(NO_ROOT, "");
            return List.of();
        }
        var current = first;
        while (!matching.isEmpty()) {
            RepositoryModelMetadata next = null;
            for (var it = matching.iterator(); it.hasNext();) {
                tick.run();
                var entry = it.next();
                if (!entry.precursorVersion().orElse("").equals(current.version())) continue;
                if (next == null) next = entry;
                else note.accept(DUPLICATE_SUCCESSOR, entry.version());
                it.remove();
            }
            if (next == null) break;
            current = next;
        }
        if (!matching.isEmpty()) {
            note.accept(BROKEN_CHAIN, current.version() + "; " +
                    String.join(", ", matching.stream().map(RepositoryModelMetadata::version).toList()));
        }
        return List.of(current);
    }
}
