package guru.interlis.validation;

import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferValue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Owned by the dataset evaluation only. Keys are small plan tokens, never entire object graphs. */
final class DatasetFunctions implements AutoCloseable {
    private record Shared(Object key, Class<?> type) {}
    private final Map<Shared, Object> shared = new java.util.LinkedHashMap<>();

    <T> T value(Object key, Class<T> type, Supplier<T> factory) {
        var token = new Shared(key, type);
        var result = shared.get(token);
        if (result == null) {
            result = java.util.Objects.requireNonNull(factory.get());
            shared.put(token, result);
        }
        return type.cast(result);
    }

    @Override public void close() {
        IllegalStateException failure = null;
        for (var value : shared.values()) {
            if (value instanceof AutoCloseable resource) {
                try {
                    resource.close();
                } catch (Exception error) {
                    if (failure == null) failure = new IllegalStateException("Failed to release session resources", error);
                    else failure.addSuppressed(error);
                }
            }
        }
        shared.clear();
        if (failure != null) throw failure;
    }

    final Map<Object, EvaluationResult> results = new HashMap<>();
    // Preserve occurrence identity even for distinct objects with equal payloads. Never deep-hash geometry.
    final IdentityHashMap<TransferValue.Structured, DatasetRuleContext.Occurrence> origins = new IdentityHashMap<>();
    final Set<Object> checked = new HashSet<>();
    private final Map<Preparation, Object> preparations = new HashMap<>();

    private record Preparation(SymbolRef function, Object input, Object qualifier, Class<?> type) { }

    <T> T prepare(SymbolRef function, Object input, Object qualifier, Class<T> type, Supplier<T> factory) {
        var key = new Preparation(function, input, qualifier, type);
        var value = preparations.get(key);
        if (value == null) {
            value = java.util.Objects.requireNonNull(factory.get());
            preparations.put(key, value);
        }
        return type.cast(value);
    }
}
