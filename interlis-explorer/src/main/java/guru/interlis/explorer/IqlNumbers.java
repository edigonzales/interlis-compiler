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

    static String key(String expression) {
        return "iql_order_key(" + expression + ")";
    }
}
