package guru.interlis.validation.functions;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.*;

import java.math.BigDecimal;
import java.util.List;

import static guru.interlis.model.TypeKind.*;
import static guru.interlis.transfer.TransferValue.Undefined.INSTANCE;

/** Exact decimal operations and row-relative sums for Math_V2_1. */
public final class MathFunctions implements ValidationFunctionProvider {
    private static final String VERSION = "2025-05-05";

    /** Creates a stateless provider. */
    public MathFunctions() {}

    @Override public void register(FunctionRegistry registry) {
        if (!registry.hasModel("Math_V2_1", VERSION)) return;
        registry.register("Math_V2_1.add", VERSION, List.of(NUMERIC, NUMERIC), NUMERIC,
                "guru.interlis.math", "1", (args, context, token) ->
                        args.getFirst() instanceof TransferValue.NumberValue a
                                && args.getLast() instanceof TransferValue.NumberValue b
                                ? number(a.exactValue().add(b.exactValue())) : INSTANCE);
        registry.register("Math_V2_1.mod", VERSION, List.of(NUMERIC, NUMERIC), NUMERIC,
                "guru.interlis.math", "1", (args, context, token) -> {
                    if (!(args.getFirst() instanceof TransferValue.NumberValue a)
                            || !(args.getLast() instanceof TransferValue.NumberValue b)
                            || b.exactValue().signum() == 0) return INSTANCE;
                    var divisor = b.exactValue().abs();
                    var remainder = a.exactValue().remainder(divisor);
                    return number(remainder.signum() < 0 ? remainder.add(divisor) : remainder);
                });
        registry.register("Math_V2_1.toNumeric", VERSION, List.of(TEXT), NUMERIC,
                "guru.interlis.math", "1", (args, context, token) -> {
                    if (!(args.getFirst() instanceof TransferValue.Text text)) return INSTANCE;
                    try {
                        return number(new BigDecimal(text.value().strip()));
                    } catch (NumberFormatException invalid) {
                        return INSTANCE;
                    }
                });
        registry.register("Math_V2_1.sum", VERSION, List.of(TEXT), NUMERIC, "guru.interlis.math", "1", new Sum(null));
    }

    private static TransferValue number(BigDecimal value) {
        return new TransferValue.NumberValue(value.toString(), value);
    }

    // The path is constant, but the starting object is different on each call.
    private record Sum(FunctionPath path) implements ValidationFunction {
        @Override public boolean requiresDataset() { return true; }
        @Override public boolean requiresRelations() { return path == null || path.requiresRelations(); }

        @Override public ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
            return new Sum(ValuePaths.literal(schema, call));
        }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (args.getFirst() == INSTANCE) return INSTANCE;
            if (path == null) return context.unsupported();
            class Accumulator implements java.util.function.Consumer<TransferValue> {
                BigDecimal total;
                @Override public void accept(TransferValue item) {
                    if (item == INSTANCE) return;
                    if (item instanceof TransferValue.NumberValue n) {
                        total = total == null ? n.exactValue() : total.add(n.exactValue());
                    } else context.unsupported();
                }
            }
            var accumulator = new Accumulator();
            context.forEachValue(path, accumulator);
            return accumulator.total == null ? INSTANCE : number(accumulator.total);
        }
    }
}
