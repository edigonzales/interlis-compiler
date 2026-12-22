package guru.interlis.validation;

import guru.interlis.transfer.TransferValue;

import java.util.List;
import java.util.function.Consumer;

/** Read-only arguments of a synchronous function call. All indices are zero-based in declaration order. */
public final class FunctionArguments {
    private final List<TransferValue> values;
    private final RuntimeObjectSet[] sets;
    private final FunctionInvoker call;

    FunctionArguments(List<TransferValue> values, RuntimeObjectSet[] sets, FunctionInvoker call) {
        this.values = values;
        this.sets = sets;
        this.call = call;
    }

    /** Number of arguments, including object sets. */
    public int size() { return values.size(); }

    /** Whether this position holds a scoped object selection (ALL or a single THIS). */
    public boolean isObjectSet(int index) {
        java.util.Objects.checkIndex(index, size());
        return sets != null && sets[index] != null;
    }

    /** Non-null scalar, object or collection argument. Throws for a scoped object selection (ALL or a single THIS). */
    public TransferValue value(int index) {
        if (isObjectSet(index)) throw new IllegalArgumentException("Expected a value argument");
        return values.get(index);
    }

    /** Returns the original objects whose surface covers the point (including boundary), in
     * traversal order. Accepts a streamed class population or a materialized structure BAG.
     * Constant arguments share a session index. Missing data or unsupported geometry leaves
     * the evaluation open. No prepared geometry survives the dataset. */
    public TransferValue coveringObjects(int index, guru.interlis.model.SymbolRef field,
                                         guru.interlis.transfer.TransferGeometry.Coordinate point,
                                         FunctionContext context) {
        var selection = context.prepareArgument(index, field, SpatialSelection.class,
                () -> new SpatialSelection(this, index, field, context));
        return selection.matches(point, context);
    }

    /** Visits selected rows synchronously in population order with their original context.
     * Read bound fields with {@link FunctionContext#attribute(guru.interlis.model.SymbolRef)}.
     * Neither rows nor their contexts may be retained. Throws for a value argument.
     */
    public void forEachObject(int index, Consumer<FunctionContext> visitor) {
        if (!isObjectSet(index)) throw new IllegalArgumentException("Expected an object set");
        sets[index].forEach(row -> visitor.accept(new FunctionContext(row, call)));
    }
}
