package guru.interlis.validation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.transfer.TransferValue;

import java.util.List;

/** Trusted, synchronous host implementation with cooperative cancellation. */
@FunctionalInterface
public interface ValidationFunction {
    /**
     * Invoked once per executable call site during planning. May inspect bound arguments,
     * constants and paths and return a specialized, thread-safe implementation.
     * The returned function is shared across sessions and must not retain session data.
     */
    default ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
        return this;
    }

    /**
     * Opts into reuse of equal calls with constant arguments in one completed dataset.
     * The result must depend only on the arguments and that dataset, never on the
     * current row, location, evaluation order or call site. Defaults to no reuse.
     */
    default boolean deterministic() {
        return false;
    }

    /** A prepared function can veto constant reuse when a literal encodes a row-dependent
     * selection. Decorators must preserve this property of their prepared implementation. */
    default boolean dependsOnCurrentRow() { return false; }

    /** Declare access to the completed dataset before preparation. Defaults to argument-only evaluation. */
    default boolean requiresDataset() {
        return false;
    }

    /** Whether this implementation needs the session's indexed association paths. */
    default boolean requiresRelations() { return false; }

    /** Opt-in contract for a deterministic, complete population BAG from one class literal.
     * A streaming consumer may traverse that population directly, bypassing materialization. */
    interface ClassPopulation extends ValidationFunction {
        @Override default boolean requiresDataset() { return true; }
        @Override default boolean deterministic() { return true; }
    }

    /** An implementation that consumes scoped ALL selections without materializing transfer objects. */
    @FunctionalInterface
    interface WithObjectSets extends ValidationFunction {
        @Override default boolean requiresDataset() { return true; }

        @Override default TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            return context.unsupported();
        }

        /** Whether a BAG supplied by a ClassPopulation may be visited as a scoped set at this position. */
        default boolean acceptsPopulation(int index) { return false; }

        /** Evaluates a single call. The arguments and their rows are valid only during the call. */
        TransferValue evaluateSets(FunctionArguments arguments, FunctionContext context, CancellationToken token);
    }

    /**
     * Evaluates immutable arguments in signature order. A returned undefined value
     * is permitted only when the declaration permits it.
     */
    TransferValue evaluate(List<TransferValue> arguments, FunctionContext context, CancellationToken cancellation);
}
