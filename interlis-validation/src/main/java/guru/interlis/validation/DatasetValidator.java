package guru.interlis.validation;

import java.util.Objects;

/** Entry point for dataset validation. */
public final class DatasetValidator {
    private DatasetValidator() { }

    /** Starts a single-caller run. The host owns the supplied empty storage. */
    public static DatasetValidationSession session(ValidationPlan plan, DatasetOptions options,
                                                   ValidationStorage storage) {
        return start(plan, options, storage, null);
    }

    /**
     * Starts a single-caller session delivering all violations to the non-null,
     * caller-owned sink. Only the retained examples are subject to the limit.
     * All arguments are required. The caller closes the session and any storage.
     */
    public static DatasetValidationSession session(ValidationPlan plan, DatasetOptions options, ValidationStorage storage,
            ValidationDiagnosticSink sink) {
        return start(plan, options, storage, Objects.requireNonNull(sink, "sink"));
    }

    private static DatasetValidationSession start(ValidationPlan plan, DatasetOptions options, ValidationStorage storage,
            ValidationDiagnosticSink sink) {
        Objects.requireNonNull(plan, "plan");
        if (plan.profile() != ValidationProfile.DATASET) {
            throw new IllegalArgumentException("Dataset validation requires a DATASET plan");
        }
        return new DatasetValidationSession(plan, Objects.requireNonNull(options, "options"),
                Objects.requireNonNull(storage, "storage"), sink);
    }
}
