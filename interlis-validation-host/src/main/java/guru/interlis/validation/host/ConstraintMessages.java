package guru.interlis.validation.host;

import guru.interlis.model.*;
import guru.interlis.validation.ValidationDiagnostic;
import guru.interlis.validation.ValidationPlan;
import java.util.*;
import java.util.function.Function;

/** Presentation only. Binding uses snapshot identities so lookup needs no name resolution per diagnostic. */
public final class ConstraintMessages implements Function<ValidationDiagnostic,String> {
    private final Map<SymbolRef,String> texts = new HashMap<>();

    /** Binds messages of loaded models. Sections for absent models remain inactive. */
    public ConstraintMessages(CompiledSchema schema, ValidationPlan plan, EffectiveValidationConfiguration config) {
        if (!schema.snapshotId().equals(plan.snapshotId())) throw new IllegalArgumentException("Different schema revisions");
        var graph = schema.semanticGraph();
        var models = new HashSet<String>();
        for (var model : schema.models()) models.add(graph.symbol(model.symbol()).orElseThrow().name().value());
        var names = new HashSet<String>();
        boolean custom = config.settings().keySet().stream().anyMatch(key -> key.startsWith("message."));
        String language = "message_" + config.language();
        for (var symbol : graph.symbols()) {
            if (!(symbol instanceof ConstraintSymbol)) continue;
            var ref = new SymbolRef(schema.snapshotId(), symbol.id());
            var attributes = symbol.header().metaAttributes().values();
            if (custom) {
                String name = plan.declarationName(ref).toString();
                names.add(name);
                var values = config.settings().get("message." + name + "." + language);
                if (values == null) values = config.settings().get("message." + name + ".message");
                if (values != null) {
                    texts.put(ref, values.getFirst().value());
                    continue;
                }
            }
            var value = attributes.getOrDefault(language, attributes.get("message"));
            if (value != null) texts.put(ref, value.text());
        }
        config.settings().forEach((key, values) -> {
            if (!key.startsWith("message.")) return;
            var name = key.substring("message.".length(), key.lastIndexOf('.'));
            if (models.contains(name.substring(0, name.indexOf('.'))) && !names.contains(name))
                throw values.getFirst().error("Unknown constraint " + name);
        });
    }

    @Override public String apply(ValidationDiagnostic diagnostic) {
        String text = texts.get(diagnostic.rule().declaration());
        return text == null ? diagnostic.message() : text;
    }
}
