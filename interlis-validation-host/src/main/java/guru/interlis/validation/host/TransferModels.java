package guru.interlis.validation.host;

import guru.interlis.model.*;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** Computes transfer roots in schema order without making the reference models validation subjects. */
public final class TransferModels {
    private TransferModels() { }

    /** Includes imported models with data topics for late reference selection, excluding validation models. */
    public static List<SymbolRef> withReferences(CompiledSchema schema, Collection<String> requested) {
        var names = Set.copyOf(requested);
        var graph = schema.semanticGraph();
        return schema.models().stream().filter(ref -> {
            var model = (ModelSymbol) graph.symbol(ref.symbol()).orElseThrow();
            if (names.contains(model.name().value())) return true;
            boolean data = false;
            for (var id : model.members()) {
                if (graph.symbol(id).orElseThrow() instanceof TopicSymbol topic) {
                    if (topic.header().has(Modifier.VIEW)) return false;
                    data = true;
                }
            }
            return data;
        }).toList();
    }
}
