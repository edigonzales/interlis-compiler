package guru.interlis.explorer;

import java.math.BigDecimal;

/** Plain spelling shared by stored values and parameters. Covers the XTF exponent and digit limits. */
final class IqlNumbers {
    private IqlNumbers() {}

    static String plain(BigDecimal value) {
        var normalized = value.stripTrailingZeros();
        if (Math.abs((long) normalized.scale()) + normalized.precision() > 65_536) {
            throw new ArithmeticException("Numeric expansion exceeds the IQL limit");
        }
        return normalized.toPlainString();
    }

    // Start from DuckDB's shortest round-trip spelling. Casting DOUBLE straight to
    // DECIMAL can introduce spurious digits even for an exact integer like 1e15.
    static String measurement(String expression) {
        return "rtrim(rtrim((" + expression + ")::VARCHAR::DECIMAL(38,18)::VARCHAR, '0'), '.')";
    }

    static String key(String expression) {
        return "iql_order_key(" + expression + ")";
    }
}
