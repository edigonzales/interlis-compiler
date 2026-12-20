package guru.interlis.validation;

/**
 * Local validation configuration.
 *
 * @param maxDiagnosticExamples number of retained example diagnostics per session
 * @param numericRounding rounds supplied numbers to model precision before validation
 * @param strictCharset checks the transfer repertoire in 2.3 and reports processing hints in 2.4
 */
public record ValidationOptions(int maxDiagnosticExamples, boolean numericRounding, boolean strictCharset) {
    /** Uses the standard permissive character repertoire. */
    public ValidationOptions(int maxDiagnosticExamples, boolean numericRounding) {
        this(maxDiagnosticExamples, numericRounding, false);
    }

    public ValidationOptions {
        if (maxDiagnosticExamples < 1) {
            throw new IllegalArgumentException("Diagnostic example limit must be positive");
        }
    }

    /** Copies these options with the requested numeric rounding policy. */
    public ValidationOptions withNumericRounding(boolean enabled) {
        return new ValidationOptions(maxDiagnosticExamples, enabled, strictCharset);
    }

    /** Returns a copy with the requested character repertoire policy. */
    public ValidationOptions withStrictCharset(boolean enabled) {
        return new ValidationOptions(maxDiagnosticExamples, numericRounding, enabled);
    }

    /** Returns the standard options (200 examples, numeric rounding, permissive repertoire). */
    public static ValidationOptions defaults() {
        return new ValidationOptions(200, true);
    }
}
