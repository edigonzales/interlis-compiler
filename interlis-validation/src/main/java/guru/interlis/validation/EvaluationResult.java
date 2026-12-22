package guru.interlis.validation;

import guru.interlis.transfer.TransferValue;

import java.util.Optional;

sealed interface EvaluationResult {
    record Known(TransferValue value, Optional<DatasetPathContext> referenceOrigin,
                 Optional<GeometryEvidence> geometryEvidence) implements EvaluationResult {
        Known(TransferValue value) {
            this(value, Optional.empty());
        }

        Known(TransferValue value, Optional<DatasetPathContext> referenceOrigin) {
            this(value, referenceOrigin, Optional.empty());
        }
    }
    record KnownObjects(java.util.function.Supplier<java.util.List<ObjectHandle>> firstTwo,
                        java.util.function.LongSupplier size, java.util.function.Supplier<java.util.List<ObjectHandle>> all,
                        Optional<BlockedByViolation> blocked) implements EvaluationResult {

        KnownObjects(java.util.List<ObjectHandle> handles) {
            this(() -> handles, handles::size, () -> handles, Optional.empty());
        }
    }
    record KnownNumber(NumericSemantics.Number value) implements EvaluationResult { }
    // An omitted collection remains undefined for DEFINED and ordinary expressions.
    // Only elementCount needs to distinguish why the terminal attribute was absent.
    record UndefinedByData(boolean comparison, Cause cause) implements EvaluationResult {
        enum Cause { VALUE, NULL_PARTNER, EMPTY_COLLECTION, INCOMPLETE_COLLECTION }
        static final UndefinedByData EMPTY_COLLECTION = new UndefinedByData(false, Cause.EMPTY_COLLECTION);
        static final UndefinedByData INCOMPLETE_COLLECTION = new UndefinedByData(false, Cause.INCOMPLETE_COLLECTION);

        UndefinedByData(boolean comparison) {
            this(comparison, Cause.VALUE);
        }

        UndefinedByData(boolean comparison, boolean nullPartner) {
            this(comparison, nullPartner ? Cause.NULL_PARTNER : Cause.VALUE);
        }

        boolean nullPartner() {
            return cause == Cause.NULL_PARTNER;
        }

        boolean omittedCollection() {
            return cause == Cause.EMPTY_COLLECTION || cause == Cause.INCOMPLETE_COLLECTION;
        }
    }
    enum MissingContext implements EvaluationResult { POPULATION, OBJECT_TYPE, ATTRIBUTE_VALUE, PARAMETER, UNIT_CONVERSION, DERIVATION_CYCLE, DATASET_REFERENCE, STRUCTURE_PARENT, VIEW_ROW }
    record BlockedByViolation(DataLocation cause, Optional<TransferValue.InvalidGeometry> geometry) implements EvaluationResult {
        BlockedByViolation(DataLocation cause) {
            this(cause, Optional.empty());
        }
    }
    enum Unsupported implements EvaluationResult { INSTANCE }
}
