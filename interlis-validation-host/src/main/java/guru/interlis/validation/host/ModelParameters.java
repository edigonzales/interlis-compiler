package guru.interlis.validation.host;

import guru.interlis.model.*;
import guru.interlis.model.query.TypeRelations;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.RuntimeBindings;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Optional;
import java.util.List;

/** Typed parameter binding for applications with a compiled schema and explicit local settings. */
public final class ModelParameters {
    private ModelParameters() { }

    /**
     * Returns new bindings for the same schema. Explicit values use qualified name=value syntax.
     * A resolved scope supplies IliVRuntime_V1_0.Scope when declared and the optional typed parameter.
     * Unknown, repeated or ill-typed parameters throw IllegalArgumentException.
     */
    public static RuntimeBindings bind(CompiledSchema schema, RuntimeBindings bindings, List<String> explicit,
                                       Optional<String> scope, Optional<String> target) {
        var options = new ArrayList<>(explicit);
        String scopeKey = "IliVRuntime_V1_0.Scope=";
        if (scope.isPresent() && !schema.queries().findQualifiedName(QualifiedName.of("IliVRuntime_V1_0", "Scope")).isEmpty()) {
            if (options.stream().filter(p -> p.startsWith(scopeKey)).count() > 1)
                throw new IllegalArgumentException("Repeated parameter IliVRuntime_V1_0.Scope");
            options.removeIf(p -> p.startsWith(scopeKey));
            options.add(scopeKey + scope.get());
        }
        if (target.isPresent()) {
            if (scope.isEmpty()) throw new IllegalArgumentException("Missing scope for " + target.get());
            options.add(target.get() + "=" + scope.get());
        }
        if (options.isEmpty()) return bindings;
        var graph = schema.semanticGraph();
        var types = new TypeRelations(graph);
        var values = new HashMap<>(bindings.parameters());
        for (var option : options) {
            int equals = option.indexOf('=');
            if (equals < 1) throw new IllegalArgumentException("Expected parameter Model.Name=value");
            var key = option.substring(0, equals);
            var name = QualifiedName.of(key.split("\\.", -1));
            var refs = schema.queries().findQualifiedName(name);
            if (refs.size() != 1 || !(graph.symbol(refs.getFirst().symbol()).orElseThrow() instanceof ParameterSymbol parameter)
                    || !(parameter.owner().flatMap(graph::symbol).orElseThrow() instanceof ModelSymbol)) {
                throw new IllegalArgumentException("Unknown model parameter " + key);
            }
            var resolved = types.resolveAliases(new TypeRef(schema.snapshotId(), parameter.typeId())).known().orElseThrow();
            var type = graph.type(resolved.effectiveType()).orElseThrow();
            var value = parse(key, type, option.substring(equals + 1));
            if (values.putIfAbsent(refs.getFirst(), value) != null)
                throw new IllegalArgumentException("Repeated parameter " + key);
        }
        return new RuntimeBindings(values, bindings.functions(), bindings.geometry());
    }

    private static TransferValue parse(String name, TypeDescriptor type, String raw) {
        if (type instanceof TextType text && raw.codePointCount(0, raw.length()) <= text.maxLength().orElse(Integer.MAX_VALUE))
            return new TransferValue.Text(raw);
        if (type.kind() == TypeKind.BOOLEAN && (raw.equals("true") || raw.equals("false")))
            return new TransferValue.BooleanValue(Boolean.parseBoolean(raw));
        if (type instanceof NumericType number && raw.matches("[+-]?[0-9]+(?:[.][0-9]+)?")) {
            var value = new BigDecimal(raw);
            var bounds = number.range();
            if (bounds.minimum().stream().allMatch(limit -> value.compareTo(limit.exactValue()) >= 0
                    && value.stripTrailingZeros().scale() <= limit.exactValue().scale())
                    && bounds.maximum().stream().allMatch(limit -> value.compareTo(limit.exactValue()) <= 0)) {
                return new TransferValue.NumberValue(raw, value);
            }
        }
        throw new IllegalArgumentException("Invalid or unsupported " + type.kind() + " parameter " + name);
    }
}
