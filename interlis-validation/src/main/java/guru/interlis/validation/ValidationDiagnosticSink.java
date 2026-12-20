package guru.interlis.validation;

/**
 * Receives every diagnostic synchronously in detection order, including those beyond
 * the report's example limit. The caller owns the sink and must not re-enter the
 * session. A runtime exception propagates to the caller and terminates validation.
 * A notification does not imply that the input or the session completed.
 */
@FunctionalInterface
public interface ValidationDiagnosticSink {
    /** Receives one non-null immutable diagnostic for the session's schema revision. */
    void accept(ValidationDiagnostic diagnostic);
}
